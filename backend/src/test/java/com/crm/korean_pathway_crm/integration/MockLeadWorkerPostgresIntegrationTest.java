package com.crm.korean_pathway_crm.integration;

import com.crm.korean_pathway_crm.integration.repository.IntegrationEventRepository;
import com.crm.korean_pathway_crm.integration.enums.WorkerOutcome;
import com.crm.korean_pathway_crm.integration.repository.IntegrationEventRepository.Claim;
import com.crm.korean_pathway_crm.integration.service.MockLeadEventProcessor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import tools.jackson.databind.json.JsonMapper;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;

@SpringBootTest(properties = {
        "spring.datasource.url=${MIGRATION_TEST_DB_URL}",
        "spring.datasource.username=${MIGRATION_TEST_DB_USERNAME}",
        "spring.datasource.password=${MIGRATION_TEST_DB_PASSWORD}",
        "spring.datasource.driver-class-name=org.postgresql.Driver",
        "spring.flyway.enabled=true",
        "spring.jpa.hibernate.ddl-auto=validate"
})
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "MIGRATION_TEST_DB_URL", matches = ".+")
class MockLeadWorkerPostgresIntegrationTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired JsonMapper json;
    @Autowired MockLeadEventProcessor processor;
    @MockitoSpyBean IntegrationEventRepository inbox;

    @Test
    void rollsBackLeadWhenFinishingEventFailsAndRejectsStaleClaimAfterRecovery() {
        UUID eventId = UUID.randomUUID();
        String phone = "+849" + ThreadLocalRandom.current().nextInt(10_000_000, 100_000_000);
        String fullName = "Webhook worker " + eventId;
        String metadata = json.writeValueAsString(Map.of("fullName", fullName, "phone", phone));
        assertThat(inbox.insertIfAbsent(eventId, "MOCK", "worker-test", eventId.toString(), metadata)).isOne();
        assertThat(inbox.readMockQueueSnapshot().ready()).isOne();

        Claim first = inbox.claimNextMockEvent().orElseThrow();
        assertThat(first.id()).isEqualTo(eventId);
        // JDBC ghi kết quả sau khi JPA đã flush Lead. Lỗi ở đây phải rollback cả hai.
        doThrow(new IllegalStateException("simulated failure after lead flush")).when(inbox)
                .finish(eq(first), any(UUID.class), isNull(), isNull());
        assertThatThrownBy(() -> processor.process(first)).hasRootCauseInstanceOf(IllegalStateException.class);
        assertThat(countContacts(phone)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM persons WHERE full_name = ?", Integer.class, fullName))
                .isZero();
        assertThat(state(eventId)).isEqualTo("PROCESSING");

        assertThat(inbox.recordFailure(first, "PROCESSING_FAILED")).isEqualTo(WorkerOutcome.RETRY);
        assertThat(state(eventId)).isEqualTo("RETRY");
        assertThat(inbox.readMockQueueSnapshot().retryWaiting()).isOne();
        assertThat(inbox.claimNextMockEvent()).isEmpty();
        jdbc.update("UPDATE integration_events SET next_attempt_at = received_at WHERE id = ?", eventId);
        Claim interrupted = inbox.claimNextMockEvent().orElseThrow();
        assertThat(interrupted.attempt()).isEqualTo(2);

        jdbc.update("UPDATE integration_events SET lease_until = received_at WHERE id = ?", eventId);
        assertThat(inbox.readMockQueueSnapshot().leaseExpired()).isOne();
        Claim recovered = inbox.claimNextMockEvent().orElseThrow();
        assertThat(recovered.attempt()).isEqualTo(3);
        assertThat(processor.process(interrupted).outcome()).isEqualTo(WorkerOutcome.STALE);
        assertThat(inbox.recordFailure(interrupted, "PROCESSING_FAILED")).isEqualTo(WorkerOutcome.STALE);
        assertThat(countContacts(phone)).isZero();

        var result = processor.process(recovered);
        assertThat(result.outcome()).isEqualTo(WorkerOutcome.DONE);
        assertThat(result.endToEnd()).isPositive();
        assertThat(state(eventId)).isEqualTo("DONE");
        assertThat(countContacts(phone)).isOne();
        assertThat(jdbc.queryForObject("SELECT lead_id FROM integration_events WHERE id = ?", UUID.class, eventId))
                .isNotNull();
    }

    private int countContacts(String phone) {
        return jdbc.queryForObject("SELECT count(*) FROM person_contacts WHERE normalized_value = ?", Integer.class, phone);
    }

    private String state(UUID id) {
        return jdbc.queryForObject("SELECT state FROM integration_events WHERE id = ?", String.class, id);
    }
}
