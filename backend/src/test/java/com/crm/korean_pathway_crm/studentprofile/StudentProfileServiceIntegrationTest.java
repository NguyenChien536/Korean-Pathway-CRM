package com.crm.korean_pathway_crm.studentprofile;

import com.crm.korean_pathway_crm.customer.entity.Customer;
import com.crm.korean_pathway_crm.customer.enums.CustomerStatus;
import com.crm.korean_pathway_crm.customer.repository.CustomerRepository;
import com.crm.korean_pathway_crm.exception.AppException;
import com.crm.korean_pathway_crm.exception.ErrorCode;
import com.crm.korean_pathway_crm.person.entity.Person;
import com.crm.korean_pathway_crm.person.repository.PersonRepository;
import com.crm.korean_pathway_crm.role.entity.Role;
import com.crm.korean_pathway_crm.role.repository.RoleRepository;
import com.crm.korean_pathway_crm.studentprofile.dto.request.StudentProfileCreationRequest;
import com.crm.korean_pathway_crm.studentprofile.dto.request.StudentProfileFilterRequest;
import com.crm.korean_pathway_crm.studentprofile.enums.StudentProfileStatus;
import com.crm.korean_pathway_crm.studentprofile.repository.StudentProfileRepository;
import com.crm.korean_pathway_crm.studentprofile.service.StudentProfileService;
import com.crm.korean_pathway_crm.user.entity.User;
import com.crm.korean_pathway_crm.user.repository.UserRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(properties =
        "spring.datasource.url=jdbc:h2:mem:student_profile_create;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1")
@ActiveProfiles("test")
@Transactional // Fixture của từng test được rollback, tránh pipeline/visa của test trước ảnh hưởng test sau.
class StudentProfileServiceIntegrationTest {
    @Autowired StudentProfileService service;
    @Autowired StudentProfileRepository profiles;
    @Autowired CustomerRepository customers;
    @Autowired PersonRepository persons;
    @Autowired UserRepository users;
    @Autowired RoleRepository roles;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager entityManager;

    private User counselor;
    private Customer customer;
    private UUID pipelineId;
    private UUID initialStageId;

    @BeforeEach
    void setUp() {
        counselor = createUser("COUNSELOR");
        Person person = persons.saveAndFlush(Person.builder().fullName("Nguyễn Văn An").build());
        customer = customers.saveAndFlush(Customer.builder().personId(person.getId())
                .customerNumber("CUS-" + UUID.randomUUID()).assignedTo(counselor.getId()).build());
        pipelineId = UUID.randomUUID();
        initialStageId = UUID.randomUUID();
        jdbc.update("""
                insert into pipelines (id, code, name, entity_type, is_default, status, created_at, updated_at)
                values (?, ?, 'Student', 'STUDENT_PROFILE', true, 'ACTIVE', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """, pipelineId, pipelineId.toString());
        jdbc.update("""
                insert into pipeline_stages (id, pipeline_id, code, name, order_index, category,
                    is_initial, is_terminal, status, created_at)
                values (?, ?, 'DOCUMENT_PREPARATION', 'Prepare', 10, 'OPEN', true, false, 'ACTIVE', CURRENT_TIMESTAMP)
                """, initialStageId, pipelineId);
        jdbc.update("insert into visa_types (code, name, status) values ('D-4-1', 'Language', 'ACTIVE')");
        login(counselor, "PROFILES.CREATE");
    }

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void readsOnlyAssignedProfilesBeforePaginationAndHidesDeletedProfiles() {
        var own = service.create(request());
        var hidden = service.create(request());
        var removed = profiles.findById(hidden.getId()).orElseThrow();
        removed.setDeletedAt(LocalDateTime.now(ZoneOffset.UTC));
        profiles.saveAndFlush(removed);
        User other = createUser("COUNSELOR");
        var copy = com.crm.korean_pathway_crm.studentprofile.entity.StudentProfile.builder()
                .customerId(customer.getId()).profileNumber("PRO-" + UUID.randomUUID())
                .pipelineId(pipelineId).stageId(initialStageId).counselorId(other.getId()).build();
        profiles.saveAndFlush(copy);
        login(counselor, "PROFILES.READ");
        var filter = new StudentProfileFilterRequest();
        filter.setSize(1);
        assertThat(service.getAll(filter).getTotalElements()).isEqualTo(1);
        assertThat(service.getAll(filter).getContent().get(0).getId()).isEqualTo(own.getId());
        assertThat(service.getById(own.getId()).getId()).isEqualTo(own.getId());
        assertError(ErrorCode.PROFILE_NOT_FOUND, () -> service.getById(copy.getId()));
        assertError(ErrorCode.PROFILE_NOT_FOUND, () -> service.getById(hidden.getId()));
        filter.setCounselorId(other.getId());
        assertThat(service.getAll(filter).getTotalElements()).isZero();
        login(createUser("MANAGER"), "PROFILES.READ");
        assertThat(service.getAll(new StudentProfileFilterRequest()).getTotalElements()).isEqualTo(2);
        assertThat(service.getById(copy.getId()).getId()).isEqualTo(copy.getId());
    }

    @Test
    void profileReadRequiresAuthorityAndRejectsInvalidSorting() {
        var own = service.create(request());
        assertThatThrownBy(() -> service.getById(own.getId())).isInstanceOf(AccessDeniedException.class);
        login(counselor, "PROFILES.READ");
        var filter = new StudentProfileFilterRequest();
        filter.setSortBy("passwordHash");
        assertError(ErrorCode.INVALID_PARAMETER, () -> service.getAll(filter));
    }

    @Test
    void createsProfileWithServerOwnedFieldsAndInitialHistory() {
        StudentProfileCreationRequest request = request();
        request.setTargetMajor("  Korean language  ");
        request.setVisaTypeCode(" d-4-1 ");
        var response = service.create(request);

        assertThat(response.getId()).isNotNull();
        assertThat(response.getCustomerId()).isEqualTo(customer.getId());
        assertThat(response.getProfileNumber()).startsWith("PRO-");
        assertThat(response.getPipelineId()).isEqualTo(pipelineId);
        assertThat(response.getStageId()).isEqualTo(initialStageId);
        assertThat(response.getCounselorId()).isEqualTo(counselor.getId());
        assertThat(response.getTargetMajor()).isEqualTo("Korean language");
        assertThat(response.getVisaTypeCode()).isEqualTo("D-4-1");
        assertThat(response.getStatus()).isEqualTo(StudentProfileStatus.OPEN);
        assertThat(response.getCreatedBy()).isEqualTo(counselor.getId());
        assertThat(profiles.findById(response.getId()).orElseThrow().getCurrencyCode()).isEqualTo("VND");
        assertThat(count("stage_history", response.getId())).isEqualTo(1);
        assertThat(count("student_profile_status_history", response.getId())).isEqualTo(1);
    }

    @Test
    void oneCustomerMayHaveSeparateProfileCycles() {
        var first = service.create(request());
        var second = service.create(request());
        assertThat(first.getId()).isNotEqualTo(second.getId());
        assertThat(first.getProfileNumber()).isNotEqualTo(second.getProfileNumber());
        assertThat(first.getCustomerId()).isEqualTo(second.getCustomerId());
    }

    @Test
    void rejectsOtherCounselorEvenWithCreateAuthority() {
        login(createUser("COUNSELOR"), "PROFILES.CREATE");
        assertError(ErrorCode.CUSTOMER_NOT_FOUND, () -> service.create(request()));
        assertThat(profiles.count()).isZero();
    }

    @Test
    void rejectsCustomerThatIsBlockedOrHasDeletedPerson() {
        customer.setStatus(CustomerStatus.BLOCKED);
        customers.saveAndFlush(customer);
        assertError(ErrorCode.CUSTOMER_NOT_ELIGIBLE_FOR_PROFILE, () -> service.create(request()));
        customer.setStatus(CustomerStatus.ACTIVE);
        customers.saveAndFlush(customer);
        Person person = persons.findById(customer.getPersonId()).orElseThrow();
        person.setDeletedAt(LocalDateTime.now(ZoneOffset.UTC));
        persons.saveAndFlush(person);
        assertError(ErrorCode.CUSTOMER_NOT_FOUND, () -> service.create(request()));
        assertThat(profiles.count()).isZero();
    }

    @Test
    void rejectsInactiveVisaAndUnavailableInitialStage() {
        jdbc.update("update visa_types set status = 'INACTIVE' where code = 'D-4-1'");
        StudentProfileCreationRequest request = request();
        request.setVisaTypeCode("D-4-1");
        assertError(ErrorCode.VISA_TYPE_UNAVAILABLE, () -> service.create(request));
        jdbc.update("update pipeline_stages set status = 'INACTIVE' where id = ?", initialStageId);
        assertError(ErrorCode.PROFILE_INITIAL_STAGE_NOT_CONFIGURED, () -> service.create(request()));
        assertThat(profiles.count()).isZero();
    }

    @Test
    void requiresProfilePipelineAndAuthority() {
        jdbc.update("update pipelines set status = 'INACTIVE' where id = ?", pipelineId);
        assertError(ErrorCode.PROFILE_PIPELINE_NOT_CONFIGURED, () -> service.create(request()));
        jdbc.update("update pipelines set status = 'ACTIVE' where id = ?", pipelineId);
        login(counselor, "CUSTOMERS.READ");
        assertThatThrownBy(() -> service.create(request())).isInstanceOf(AccessDeniedException.class);
        assertThat(profiles.count()).isZero();
    }

    private StudentProfileCreationRequest request() {
        StudentProfileCreationRequest request = new StudentProfileCreationRequest();
        request.setCustomerId(customer.getId());
        request.setTargetIntake("2027 Spring");
        return request;
    }

    private User createUser(String code) {
        Role role = roles.findByCodeIgnoreCase(code).orElseGet(() -> roles.saveAndFlush(
                Role.builder().code(code).name(code).build()));
        String username = UUID.randomUUID().toString();
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        return users.saveAndFlush(User.builder().username(username).email(username + "@test.local")
                .fullName("Counselor").passwordHash("test-only").role(role)
                .createdAt(now).updatedAt(now).build());
    }

    private void login(User actor, String authority) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                actor.getId().toString(), null, List.of(new SimpleGrantedAuthority(authority))));
    }

    private int count(String table, UUID profileId) {
        entityManager.flush();
        return jdbc.queryForObject("select count(*) from " + table + " where student_profile_id = ?",
                Integer.class, profileId);
    }

    private void assertError(ErrorCode expected, Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(AppException.class,
                error -> assertThat(error.getErrorCode()).isEqualTo(expected));
    }
}
