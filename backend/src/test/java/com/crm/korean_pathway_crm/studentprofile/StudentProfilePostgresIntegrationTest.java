package com.crm.korean_pathway_crm.studentprofile;

import com.crm.korean_pathway_crm.customer.entity.Customer;
import com.crm.korean_pathway_crm.customer.repository.CustomerRepository;
import com.crm.korean_pathway_crm.person.entity.Person;
import com.crm.korean_pathway_crm.person.repository.PersonRepository;
import com.crm.korean_pathway_crm.role.repository.RoleRepository;
import com.crm.korean_pathway_crm.studentprofile.dto.request.StudentProfileCreationRequest;
import com.crm.korean_pathway_crm.studentprofile.enums.StudentProfileStatus;
import com.crm.korean_pathway_crm.studentprofile.service.StudentProfileService;
import com.crm.korean_pathway_crm.user.entity.User;
import com.crm.korean_pathway_crm.user.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

// Chỉ chạy với database PostgreSQL riêng cho test; Flyway tạo catalog và các FK/trigger thật.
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
class StudentProfilePostgresIntegrationTest {
    @Autowired StudentProfileService service;
    @Autowired CustomerRepository customers;
    @Autowired PersonRepository persons;
    @Autowired UserRepository users;
    @Autowired RoleRepository roles;
    @Autowired JdbcTemplate jdbc;

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void createsProfileAndBothHistoriesOnMigratedPostgresSchema() {
        String username = "profile_pg_" + UUID.randomUUID();
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        User counselor = users.saveAndFlush(User.builder().username(username).email(username + "@test.local")
                .fullName("Counselor test").passwordHash("test-only")
                .role(roles.findByCodeIgnoreCase("COUNSELOR").orElseThrow())
                .createdAt(now).updatedAt(now).build());
        Person person = persons.saveAndFlush(Person.builder().fullName("Nguyễn Văn An").build());
        Customer customer = customers.saveAndFlush(Customer.builder().personId(person.getId())
                .customerNumber("CUS-" + UUID.randomUUID()).assignedTo(counselor.getId()).build());
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                counselor.getId().toString(), null, List.of(new SimpleGrantedAuthority("PROFILES.CREATE"))));

        StudentProfileCreationRequest request = new StudentProfileCreationRequest();
        request.setCustomerId(customer.getId());
        request.setVisaTypeCode("D-4-1");
        request.setTargetIntake("2027 Spring");
        var response = service.create(request);

        assertThat(response.getStatus()).isEqualTo(StudentProfileStatus.OPEN);
        assertThat(response.getCounselorId()).isEqualTo(counselor.getId());
        assertThat(response.getVisaTypeCode()).isEqualTo("D-4-1");
        assertThat(jdbc.queryForObject("select count(*) from student_profiles where id = ?",
                Integer.class, response.getId())).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from stage_history where student_profile_id = ?",
                Integer.class, response.getId())).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from student_profile_status_history where student_profile_id = ?",
                Integer.class, response.getId())).isEqualTo(1);
    }
}
