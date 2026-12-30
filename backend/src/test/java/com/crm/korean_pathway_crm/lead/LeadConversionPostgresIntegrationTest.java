package com.crm.korean_pathway_crm.lead;

import com.crm.korean_pathway_crm.contract.entity.Contract;
import com.crm.korean_pathway_crm.customer.entity.Customer;
import com.crm.korean_pathway_crm.exception.AppException;
import com.crm.korean_pathway_crm.exception.ErrorCode;
import com.crm.korean_pathway_crm.lead.dto.request.LeadConversionRequest;
import com.crm.korean_pathway_crm.lead.entity.Lead;
import com.crm.korean_pathway_crm.lead.entity.LeadConversion;
import com.crm.korean_pathway_crm.lead.enums.LeadStatus;
import com.crm.korean_pathway_crm.lead.mapper.LeadConversionMapper;
import com.crm.korean_pathway_crm.lead.repository.LeadRepository;
import com.crm.korean_pathway_crm.lead.service.LeadConversionService;
import com.crm.korean_pathway_crm.person.entity.Person;
import com.crm.korean_pathway_crm.person.repository.PersonRepository;
import com.crm.korean_pathway_crm.role.repository.RoleRepository;
import com.crm.korean_pathway_crm.user.entity.User;
import com.crm.korean_pathway_crm.user.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;

// Chạy trên PostgreSQL riêng cho test: Flyway tạo schema thật, Hibernate chỉ validate.
// Không trỏ MIGRATION_TEST_DB_URL tới database dev vì các bài test này có ghi dữ liệu.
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
class LeadConversionPostgresIntegrationTest {
    @Autowired LeadConversionService service;
    @Autowired LeadRepository leads;
    @Autowired PersonRepository persons;
    @Autowired UserRepository users;
    @Autowired RoleRepository roles;
    @Autowired JdbcTemplate jdbc;
    @MockitoSpyBean LeadConversionMapper mapper;

    private User counselor;
    private Lead lead;
    private UUID initialStageId;
    private String contractNumber;
    private final LocalDateTime signedAt = LocalDateTime.of(2026, 1, 15, 2, 0);

    @BeforeEach
    void setUp() {
        UUID pipelineId = jdbc.queryForObject("select id from pipelines where code = 'LEAD_DEFAULT'", UUID.class);
        initialStageId = jdbc.queryForObject(
                "select id from pipeline_stages where pipeline_id = ? and code = 'NEW'", UUID.class, pipelineId);
        String username = "pg_" + UUID.randomUUID();
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        counselor = users.saveAndFlush(User.builder().username(username).email(username + "@test.local")
                .fullName("Counselor test").passwordHash("test-only")
                .role(roles.findByCodeIgnoreCase("COUNSELOR").orElseThrow())
                .createdAt(now).updatedAt(now).build());
        Person person = persons.saveAndFlush(Person.builder().fullName("Nguyễn Văn An").build());
        lead = leads.saveAndFlush(Lead.builder().personId(person.getId()).pipelineId(pipelineId)
                .stageId(initialStageId).assignedTo(counselor.getId()).build());
        contractNumber = "PAPER-" + UUID.randomUUID();
        login();
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @Timeout(30)
    void simultaneousRetriesCreateOnlyOneCustomerAndOneHistorySet() throws Exception {
        var executor = Executors.newFixedThreadPool(2);
        var ready = new CountDownLatch(2);
        try {
            var first = executor.submit(() -> convertAfterBothWorkersReady(ready));
            var second = executor.submit(() -> convertAfterBothWorkersReady(ready));
            UUID firstId = first.get(20, TimeUnit.SECONDS);
            UUID secondId = second.get(20, TimeUnit.SECONDS);
            assertThat(secondId).isEqualTo(firstId);
            assertThat(count("customers", "person_id", lead.getPersonId())).isEqualTo(1);
            assertThat(count("contracts", "contract_number", contractNumber)).isEqualTo(1);
            assertThat(count("lead_conversions", "lead_id", lead.getId())).isEqualTo(1);
            assertThat(count("stage_history", "lead_id", lead.getId())).isEqualTo(1);
            assertThat(count("lead_status_history", "lead_id", lead.getId())).isEqualTo(1);
            assertThat(leads.findById(lead.getId()).orElseThrow().getStatus()).isEqualTo(LeadStatus.CONVERTED);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void retryWithDifferentContractIsRejectedWithoutNewWrites() {
        UUID firstId = service.convert(lead.getId(), request(contractNumber)).getConversionId();
        assertThat(service.convert(lead.getId(), request("  " + contractNumber + "  ")).getConversionId())
                .isEqualTo(firstId);
        assertThatThrownBy(() -> service.convert(lead.getId(), request(contractNumber + "-CHANGED")))
                .isInstanceOfSatisfying(AppException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.LEAD_CONVERSION_CONFLICT));
        assertThat(count("customers", "person_id", lead.getPersonId())).isEqualTo(1);
        assertThat(count("lead_conversions", "lead_id", lead.getId())).isEqualTo(1);
    }

    @Test
    void exceptionAfterFlushRollsBackAllWrites() {
        // Service đã flush Customer, Contract và Lead trước khi mapper ném lỗi.
        // @Transactional phải hoàn tác cả các câu SQL đã gửi xuống PostgreSQL.
        doThrow(new IllegalStateException("Simulated response error")).when(mapper)
                .toResponse(any(LeadConversion.class), any(Customer.class), any(Contract.class));
        assertThatThrownBy(() -> service.convert(lead.getId(), request(contractNumber)))
                .isInstanceOf(IllegalStateException.class);
        assertThat(count("customers", "person_id", lead.getPersonId())).isZero();
        assertThat(count("contracts", "contract_number", contractNumber)).isZero();
        assertThat(count("lead_conversions", "lead_id", lead.getId())).isZero();
        assertThat(count("stage_history", "lead_id", lead.getId())).isZero();
        assertThat(count("lead_status_history", "lead_id", lead.getId())).isZero();
        Lead stored = leads.findById(lead.getId()).orElseThrow();
        assertThat(stored.getStatus()).isEqualTo(LeadStatus.OPEN);
        assertThat(stored.getStageId()).isEqualTo(initialStageId);
        assertThat(stored.getConvertedAt()).isNull();
    }

    private UUID convertAfterBothWorkersReady(CountDownLatch ready) throws InterruptedException {
        login(); // SecurityContextHolder thuộc từng thread, không tự truyền từ thread test.
        try {
            ready.countDown();
            ready.await();
            return service.convert(lead.getId(), request(contractNumber)).getConversionId();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private void login() {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                counselor.getId().toString(), null,
                List.of(new SimpleGrantedAuthority("LEADS.CONVERT"))));
    }

    private LeadConversionRequest request(String number) {
        LeadConversionRequest request = new LeadConversionRequest();
        request.setExpectedVersion(0L);
        request.setContractNumber(number);
        request.setContractSignedAt(signedAt);
        request.setNotes("Hợp đồng giấy đã ký");
        return request;
    }

    private int count(String table, String column, Object value) {
        // table/column chỉ là hằng số trong test, không nhận dữ liệu từ người dùng.
        return jdbc.queryForObject("select count(*) from " + table + " where " + column + " = ?",
                Integer.class, value);
    }
}
