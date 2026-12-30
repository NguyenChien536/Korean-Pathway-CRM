package com.crm.korean_pathway_crm.concurrency;

import com.crm.korean_pathway_crm.activity.dto.request.ActivityCreationRequest;
import com.crm.korean_pathway_crm.activity.enums.ActivityType;
import com.crm.korean_pathway_crm.activity.service.ActivityService;
import com.crm.korean_pathway_crm.customer.dto.request.CustomerUpdateRequest;
import com.crm.korean_pathway_crm.customer.entity.Customer;
import com.crm.korean_pathway_crm.customer.repository.CustomerRepository;
import com.crm.korean_pathway_crm.customer.service.CustomerService;
import com.crm.korean_pathway_crm.exception.AppException;
import com.crm.korean_pathway_crm.exception.ErrorCode;
import com.crm.korean_pathway_crm.lead.dto.request.LeadUpdateRequest;
import com.crm.korean_pathway_crm.lead.dto.request.LeadStageUpdateRequest;
import com.crm.korean_pathway_crm.lead.entity.Lead;
import com.crm.korean_pathway_crm.lead.repository.LeadRepository;
import com.crm.korean_pathway_crm.lead.service.LeadService;
import com.crm.korean_pathway_crm.lead.service.LeadStageService;
import com.crm.korean_pathway_crm.lead.enums.LeadStatus;
import com.crm.korean_pathway_crm.permission.dto.RolePermissionRequest;
import com.crm.korean_pathway_crm.person.entity.Person;
import com.crm.korean_pathway_crm.person.enums.PersonContactType;
import com.crm.korean_pathway_crm.person.repository.PersonRepository;
import com.crm.korean_pathway_crm.person.service.PersonContactService;
import com.crm.korean_pathway_crm.role.dto.RoleRequest;
import com.crm.korean_pathway_crm.role.entity.Role;
import com.crm.korean_pathway_crm.role.repository.RoleRepository;
import com.crm.korean_pathway_crm.role.service.RoleService;
import com.crm.korean_pathway_crm.user.dto.request.MyInfoUpdateRequest;
import com.crm.korean_pathway_crm.user.dto.request.UserUpdateRequest;
import com.crm.korean_pathway_crm.user.entity.User;
import com.crm.korean_pathway_crm.user.repository.UserRepository;
import com.crm.korean_pathway_crm.user.service.UserService;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.*;

// Dùng DB test riêng: Flyway chạy schema thật, Hibernate chỉ validate; không bọc test trong transaction.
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
class CrmVersionPostgresIntegrationTest {
    private static final java.util.concurrent.atomic.AtomicLong PHONE_SEQUENCE =
            new java.util.concurrent.atomic.AtomicLong(System.currentTimeMillis());
    @Autowired LeadRepository leads;
    @Autowired LeadService leadService;
    @Autowired LeadStageService stageService;
    @Autowired ActivityService activityService;
    @Autowired PlatformTransactionManager transactionManager;
    @Autowired PersonRepository persons;
    @Autowired PersonContactService contacts;
    @Autowired CustomerRepository customers;
    @Autowired CustomerService customerService;
    @Autowired UserRepository users;
    @Autowired UserService userService;
    @Autowired RoleRepository roles;
    @Autowired RoleService roleService;
    @Autowired JdbcTemplate jdbc;

    private User actor;
    private Person person;
    private Lead lead;

    @BeforeEach
    void setUp() {
        String username = "version_" + UUID.randomUUID();
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        actor = users.saveAndFlush(User.builder().username(username).email(username + "@test.local")
                .fullName("Version test").passwordHash("test-only")
                .role(roles.findByCodeIgnoreCase("SYSTEM_ADMIN").orElseThrow())
                .createdAt(now).updatedAt(now).build());
        person = persons.saveAndFlush(Person.builder().fullName("Nguyễn Văn An").build());
        UUID pipeline = jdbc.queryForObject("select id from pipelines where code = 'LEAD_DEFAULT'", UUID.class);
        UUID stage = jdbc.queryForObject("select id from pipeline_stages where pipeline_id = ? and code = 'NEW'",
                UUID.class, pipeline);
        lead = leads.saveAndFlush(Lead.builder().personId(person.getId()).pipelineId(pipeline)
                .stageId(stage).assignedTo(actor.getId()).build());
        login();
    }

    @AfterEach
    void clearContext() { SecurityContextHolder.clearContext(); }

    @Test
    @Timeout(30)
    void twoEditorsWithSameLeadVersionHaveExactlyOneWinner() throws Exception {
        var executor = Executors.newFixedThreadPool(2);
        var ready = new CountDownLatch(2);
        try {
            var first = executor.submit(() -> updateLeadAfterReady(ready, "Campaign A"));
            var second = executor.submit(() -> updateLeadAfterReady(ready, "Campaign B"));
            assertThat(List.of(first.get(20, TimeUnit.SECONDS), second.get(20, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder("saved", "conflict");
            Lead stored = leads.findById(lead.getId()).orElseThrow();
            assertThat(stored.getVersion()).isEqualTo(1L);
            assertThat(stored.getCampaignName()).isIn("Campaign A", "Campaign B");
        } finally { executor.shutdownNow(); }
    }

    @Test
    void contactOnlyChangeAdvancesPersonVersionAndRejectsOldCustomerForm() {
        Customer customer = customers.saveAndFlush(Customer.builder().personId(person.getId())
                .customerNumber("CUS-" + UUID.randomUUID()).assignedTo(actor.getId()).build());
        CustomerUpdateRequest oldForm = customerForm(customer);
        oldForm.setFullName("Tên từ màn hình cũ");
        // Thay contact ở một luồng khác, Customer chưa đổi nhưng Person đã đổi.
        contacts.createPhone(person, "0912345678");
        assertThat(persons.findById(person.getId()).orElseThrow().getVersion()).isGreaterThan(oldForm.getExpectedPersonVersion());
        assertConflict(() -> customerService.updateCustomer(customer.getId(), oldForm));
        assertThat(persons.findById(person.getId()).orElseThrow().getFullName()).isEqualTo("Nguyễn Văn An");

        CustomerUpdateRequest freshForm = customerForm(customer);
        freshForm.setPhone("0987654321");
        var response = customerService.updateCustomer(customer.getId(), freshForm);
        assertThat(response.getVersion()).isGreaterThan(freshForm.getExpectedVersion());
        assertThat(response.getPersonVersion()).isGreaterThan(freshForm.getExpectedPersonVersion());
        assertThat(response.getPhone()).isEqualTo("+84987654321");
        assertThat(response.getPersonVersion()).isEqualTo(persons.findById(person.getId()).orElseThrow().getVersion());
    }

    @Test
    void invalidContactRollsBackNameAndBothVersionsEvenAfterFlush() {
        Customer customer = customers.saveAndFlush(Customer.builder().personId(person.getId())
                .customerNumber("CUS-" + UUID.randomUUID()).assignedTo(actor.getId()).build());
        CustomerUpdateRequest form = customerForm(customer);
        form.setFullName("Tên phải rollback");
        form.setPhone("invalid");
        assertThatThrownBy(() -> customerService.updateCustomer(customer.getId(), form))
                .isInstanceOfSatisfying(AppException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.INVALID_PHONE));
        Person stored = persons.findById(person.getId()).orElseThrow();
        assertThat(stored.getFullName()).isEqualTo("Nguyễn Văn An");
        assertThat(stored.getVersion()).isEqualTo(form.getExpectedPersonVersion());
        assertThat(customers.findById(customer.getId()).orElseThrow().getVersion()).isEqualTo(form.getExpectedVersion());
    }

    @Test
    void permissionOnlyChangeInvalidatesOldRoleFormAndReturnsNewVersion() {
        Role role = roles.saveAndFlush(Role.builder().code("VERSION_" + UUID.randomUUID()).name("Custom").build());
        var changed = roleService.updateRolePermissions(role.getId(), RolePermissionRequest.builder()
                .expectedVersion(role.getVersion()).permissionCodes(Set.of("LEADS.READ")).build());
        assertThat(changed.getVersion()).isGreaterThan(role.getVersion());
        assertThat(changed.getPermissions()).extracting("code").containsExactly("LEADS.READ");
        assertConflict(() -> roleService.updateRole(role.getId(), RoleRequest.builder()
                .expectedVersion(role.getVersion()).code(role.getCode()).name("Old form").build()));
        assertConflict(() -> roleService.deleteRole(role.getId(), role.getVersion()));
        assertThat(roleService.getRolePermissions(role.getId()).getVersion()).isEqualTo(changed.getVersion());
    }

    @Test
    void selfUpdateRejectsStaleVersionButAcceptsRefreshedForm() {
        String firstPhone = "+" + PHONE_SEQUENCE.incrementAndGet();
        String secondPhone = "+" + PHONE_SEQUENCE.incrementAndGet();
        MyInfoUpdateRequest form = new MyInfoUpdateRequest();
        form.setExpectedVersion(actor.getVersion());
        form.setPhone(firstPhone);
        var first = userService.updateMyInfo(form);
        assertThat(first.getVersion()).isGreaterThan(actor.getVersion());
        form.setPhone(secondPhone);
        assertConflict(() -> userService.updateMyInfo(form));
        form.setExpectedVersion(first.getVersion());
        assertThat(userService.updateMyInfo(form).getPhone()).isEqualTo(secondPhone);
    }

    @Test
    void staleAdminDeleteCannotDisableAUserChangedAfterConfirmationDialogOpened() {
        String name = "target_" + UUID.randomUUID();
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        User target = users.saveAndFlush(User.builder().username(name).email(name + "@test.local")
                .fullName("Target").passwordHash("test-only")
                .role(roles.findByCodeIgnoreCase("COUNSELOR").orElseThrow())
                .createdAt(now).updatedAt(now).build());
        var changed = userService.updateUser(target.getId(), UserUpdateRequest.builder()
                .expectedVersion(target.getVersion()).fullName("Changed before confirmation").build());
        assertConflict(() -> userService.deleteUser(target.getId(), target.getVersion()));
        assertThat(users.findById(target.getId()).orElseThrow().isActive()).isTrue();
        userService.deleteUser(target.getId(), changed.getVersion());
        Long disabledVersion = users.findById(target.getId()).orElseThrow().getVersion();
        userService.deleteUser(target.getId(), changed.getVersion());
        assertThat(users.findById(target.getId()).orElseThrow().getVersion()).isEqualTo(disabledVersion);
        assertThat(users.findById(target.getId()).orElseThrow().isActive()).isFalse();
    }

    @Test
    void jpaVersionAlsoRejectsStaleDetachedEntityWithoutClientCheck() {
        Person stale = persons.findById(person.getId()).orElseThrow();
        contacts.createPhone(person, "0912345678");
        stale.setFullName("Stale write");
        assertThatThrownBy(() -> persons.saveAndFlush(stale)).isInstanceOf(OptimisticLockingFailureException.class);
        assertThat(contacts.findFirstValue(person.getId(), PersonContactType.PHONE)).isEqualTo("+84912345678");
        assertThat(persons.findById(person.getId()).orElseThrow().getFullName()).isEqualTo("Nguyễn Văn An");
    }

    @Test
    void stageRetryIsSafeButOldRequestCannotReplayAfterAnotherCycle() {
        UUID target = jdbc.queryForObject("select id from pipeline_stages where pipeline_id = ? "
                + "and category = 'OPEN' and not is_terminal and status = 'ACTIVE' and id <> ? limit 1",
                UUID.class, lead.getPipelineId(), lead.getStageId());
        LeadStageUpdateRequest original = stageRequest(target, 0L);
        var first = stageService.updateStage(lead.getId(), original);
        assertThat(stageService.updateStage(lead.getId(), original).getVersion()).isEqualTo(first.getVersion());
        var back = stageService.updateStage(lead.getId(), stageRequest(lead.getStageId(), first.getVersion()));
        stageService.updateStage(lead.getId(), stageRequest(target, back.getVersion()));
        assertConflict(() -> stageService.updateStage(lead.getId(), original));
        assertThat(jdbc.queryForObject("select count(*) from stage_history where lead_id = ?",
                Integer.class, lead.getId())).isEqualTo(3);
    }

    @Test
    @Timeout(30)
    void activityWaitsForLeadMutationThenChecksTheNewStatus() throws Exception {
        var executor = Executors.newSingleThreadExecutor();
        var started = new CountDownLatch(1);
        try {
            var future = new java.util.concurrent.atomic.AtomicReference<java.util.concurrent.Future<ErrorCode>>();
            new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                Lead locked = leads.findForStageUpdate(lead.getId()).orElseThrow();
                future.set(executor.submit(() -> {
                    login();
                    started.countDown();
                    try {
                        ActivityCreationRequest form = new ActivityCreationRequest();
                        form.setActivityType(ActivityType.CALL);
                        form.setSummary("Interaction from old screen");
                        activityService.createForLead(lead.getId(), form);
                        throw new AssertionError("A closed lead must reject the new activity");
                    } catch (AppException error) { return error.getErrorCode(); }
                    finally { SecurityContextHolder.clearContext(); }
                }));
                try {
                    assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
                    org.junit.jupiter.api.Assertions.assertThrows(TimeoutException.class,
                            () -> future.get().get(200, TimeUnit.MILLISECONDS));
                } catch (InterruptedException error) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(error);
                }
                UUID lost = jdbc.queryForObject("select id from pipeline_stages where pipeline_id = ? and code = 'LOST'",
                        UUID.class, lead.getPipelineId());
                locked.setStatus(LeadStatus.LOST);
                locked.setStageId(lost);
                locked.setLostReason("Test closed while activity waited");
                leads.flush();
            });
            assertThat(future.get().get(10, TimeUnit.SECONDS)).isEqualTo(ErrorCode.LEAD_ACTIVITY_NOT_ALLOWED);
            assertThat(jdbc.queryForObject("select count(*) from activities where lead_id = ?",
                    Integer.class, lead.getId())).isZero();
        } finally { executor.shutdownNow(); }
    }

    private LeadStageUpdateRequest stageRequest(UUID target, Long version) {
        LeadStageUpdateRequest form = new LeadStageUpdateRequest();
        form.setStageId(target);
        form.setExpectedVersion(version);
        return form;
    }

    private String updateLeadAfterReady(CountDownLatch ready, String campaign) throws InterruptedException {
        login();
        try {
            ready.countDown();
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            LeadUpdateRequest form = new LeadUpdateRequest();
            form.setExpectedVersion(lead.getVersion());
            form.setCampaignName(campaign);
            try { leadService.updateLead(lead.getId(), form); return "saved"; }
            catch (AppException error) {
                assertThat(error.getErrorCode()).isEqualTo(ErrorCode.CONCURRENT_MODIFICATION);
                return "conflict";
            }
        } finally { SecurityContextHolder.clearContext(); }
    }

    private CustomerUpdateRequest customerForm(Customer customer) {
        CustomerUpdateRequest form = new CustomerUpdateRequest();
        form.setExpectedVersion(customers.findById(customer.getId()).orElseThrow().getVersion());
        form.setExpectedPersonVersion(persons.findById(person.getId()).orElseThrow().getVersion());
        return form;
    }

    private void login() {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                actor.getId().toString(), null, List.of("ROLE_SYSTEM_ADMIN", "LEADS.UPDATE", "CUSTOMERS.UPDATE",
                        "CONFIGURATION.MANAGE", "ACTIVITIES.CREATE", "USERS.MANAGE").stream().map(SimpleGrantedAuthority::new).toList()));
    }

    private void assertConflict(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(AppException.class,
                error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.CONCURRENT_MODIFICATION));
    }
}
