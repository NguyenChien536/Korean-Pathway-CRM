package com.crm.korean_pathway_crm.auth;

import com.crm.korean_pathway_crm.auth.config.BootstrapAdminProperties;
import com.crm.korean_pathway_crm.auth.service.BootstrapAdminService;
import com.crm.korean_pathway_crm.role.repository.RoleRepository;
import com.crm.korean_pathway_crm.user.entity.User;
import com.crm.korean_pathway_crm.user.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.*;

// Schema riêng trên DB test; không xóa hay thay đổi các admin do test module khác tạo.
@SpringBootTest(properties = {
        "spring.datasource.url=${MIGRATION_TEST_DB_URL}",
        "spring.datasource.username=${MIGRATION_TEST_DB_USERNAME}",
        "spring.datasource.password=${MIGRATION_TEST_DB_PASSWORD}",
        "spring.datasource.driver-class-name=org.postgresql.Driver",
        "spring.datasource.hikari.connection-init-sql=SET search_path TO bootstrap_admin_test",
        "spring.flyway.enabled=true",
        "spring.flyway.schemas=bootstrap_admin_test",
        "spring.flyway.default-schema=bootstrap_admin_test",
        "spring.jpa.properties.hibernate.default_schema=bootstrap_admin_test",
        "spring.jpa.hibernate.ddl-auto=validate"
})
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "MIGRATION_TEST_DB_URL", matches = ".+")
class BootstrapAdminPostgresIntegrationTest {
    @Autowired BootstrapAdminService service;
    @Autowired BootstrapAdminProperties properties;
    @Autowired UserRepository users;
    @Autowired RoleRepository roles;
    @Autowired PasswordEncoder encoder;

    @BeforeEach
    void setUp() {
        users.deleteAllInBatch();
        properties.setUsername("render_admin");
        properties.setEmail("admin@example.test");
        properties.setFullName("Render Administrator");
        properties.setPassword("TestOnlyPassword123!");
    }

    @Test
    @Timeout(30)
    void twoConcurrentStartsCreateExactlyOneAdministrator() throws Exception {
        var executor = Executors.newFixedThreadPool(2);
        var start = new CountDownLatch(1);
        try {
            var first = executor.submit(() -> { await(start); service.initialize(); });
            var second = executor.submit(() -> { await(start); service.initialize(); });
            start.countDown();
            first.get(20, TimeUnit.SECONDS);
            second.get(20, TimeUnit.SECONDS);
            assertThat(users.countActiveByRoleCode("SYSTEM_ADMIN")).isOne();
            assertThat(users.count()).isOne();
            User admin = users.findByUsernameIgnoreCase("render_admin").orElseThrow();
            assertThat(encoder.matches(properties.getPassword(), admin.getPasswordHash())).isTrue();
            assertThat(admin.getVersion()).isZero();
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void restartWithNewCredentialsDoesNotResetOrCreateAnotherAdmin() {
        service.initialize();
        User before = users.findByUsernameIgnoreCase("render_admin").orElseThrow();
        properties.setUsername("another_admin");
        properties.setEmail("another@example.test");
        properties.setPassword("AnotherTestPassword123!");
        service.initialize();
        User after = users.findByUsernameIgnoreCase("render_admin").orElseThrow();
        assertThat(users.count()).isOne();
        assertThat(after.getId()).isEqualTo(before.getId());
        assertThat(after.getPasswordHash()).isEqualTo(before.getPasswordHash());
        assertThat(after.getVersion()).isEqualTo(before.getVersion());
        assertThat(after.getUpdatedAt()).isEqualTo(before.getUpdatedAt());
    }

    @Test
    void collisionDoesNotPromoteOrOverwriteAnExistingCounselor() {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        User counselor = users.saveAndFlush(User.builder().username("render_admin")
                .email("counselor@example.test").fullName("Existing Counselor").passwordHash("unchanged-hash")
                .role(roles.findByCodeIgnoreCase("COUNSELOR").orElseThrow())
                .createdAt(now).updatedAt(now).build());
        assertThatThrownBy(service::initialize).isInstanceOf(IllegalStateException.class);
        User after = users.findWithRoleById(counselor.getId()).orElseThrow();
        assertThat(after.getRole().getCode()).isEqualTo("COUNSELOR");
        assertThat(after.getPasswordHash()).isEqualTo("unchanged-hash");
        assertThat(users.countActiveByRoleCode("SYSTEM_ADMIN")).isZero();
        assertThat(users.count()).isOne();
    }

    private void await(CountDownLatch start) {
        try {
            if (!start.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("Test start timed out");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Test interrupted", interrupted);
        }
    }
}
