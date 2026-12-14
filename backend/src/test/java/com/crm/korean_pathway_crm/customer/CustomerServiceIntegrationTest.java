package com.crm.korean_pathway_crm.customer;

import com.crm.korean_pathway_crm.customer.entity.Customer;
import com.crm.korean_pathway_crm.customer.enums.CustomerStatus;
import com.crm.korean_pathway_crm.customer.repository.CustomerRepository;
import com.crm.korean_pathway_crm.customer.service.CustomerService;
import com.crm.korean_pathway_crm.customer.dto.request.CustomerFilterRequest;
import com.crm.korean_pathway_crm.customer.dto.request.CustomerUpdateRequest;
import com.crm.korean_pathway_crm.exception.AppException;
import com.crm.korean_pathway_crm.exception.ErrorCode;
import com.crm.korean_pathway_crm.person.entity.Person;
import com.crm.korean_pathway_crm.person.repository.PersonRepository;
import com.crm.korean_pathway_crm.person.repository.PersonContactRepository;
import com.crm.korean_pathway_crm.person.enums.PersonContactType;
import com.crm.korean_pathway_crm.person.service.PersonContactService;
import com.crm.korean_pathway_crm.role.entity.Role;
import com.crm.korean_pathway_crm.role.repository.RoleRepository;
import com.crm.korean_pathway_crm.user.entity.User;
import com.crm.korean_pathway_crm.user.repository.UserRepository;
import com.crm.korean_pathway_crm.lead.entity.Lead;
import com.crm.korean_pathway_crm.lead.repository.LeadRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(properties =
        "spring.datasource.url=jdbc:h2:mem:customer_detail;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1")
@ActiveProfiles("test")
class CustomerServiceIntegrationTest {
    @Autowired CustomerService service;
    @Autowired CustomerRepository customers;
    @Autowired PersonRepository persons;
    @Autowired PersonContactService contacts;
    @Autowired PersonContactRepository contactRepository;
    @Autowired UserRepository users;
    @Autowired RoleRepository roles;
    @Autowired LeadRepository leads;
    @Autowired JdbcTemplate jdbc;

    private User counselor;
    private Person person;
    private Customer customer;

    @BeforeEach
    void setUp() {
        counselor = createUser("COUNSELOR");
        person = persons.saveAndFlush(Person.builder().fullName("Nguyễn Văn An")
                .createdBy(counselor).updatedBy(counselor)
                .identityNumberEncrypted("must-not-be-returned").build());
        customer = customers.saveAndFlush(Customer.builder().personId(person.getId())
                .customerNumber("CUS-" + UUID.randomUUID()).assignedTo(counselor.getId())
                .createdBy(counselor.getId()).updatedBy(counselor.getId()).build());
        login(counselor, "CUSTOMERS.READ");
    }

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void readsAssignedCustomerWithCurrentPersonAndPrimaryContact() {
        contacts.createPhone(person, "0912345678");
        var primaryPhone = contacts.createPhone(person, "0987654321");
        primaryPhone.setPrimary(true);
        contactRepository.saveAndFlush(primaryPhone);
        contacts.create(person, PersonContactType.EMAIL, "an@example.com", "an@example.com");
        person = persons.findById(person.getId()).orElseThrow();
        person.setFullName("Nguyễn Văn An đã cập nhật");
        persons.saveAndFlush(person);

        var response = service.getCustomerById(customer.getId());
        assertThat(response.getId()).isEqualTo(customer.getId());
        assertThat(response.getPersonId()).isEqualTo(person.getId());
        assertThat(response.getCustomerNumber()).isEqualTo(customer.getCustomerNumber());
        assertThat(response.getFullName()).isEqualTo(person.getFullName());
        assertThat(response.getPhone()).isEqualTo("+84987654321");
        assertThat(response.getEmail()).isEqualTo("an@example.com");
        assertThat(response.getAssignedTo()).isEqualTo(counselor.getId());
        assertThat(response.getStatus()).isEqualTo(CustomerStatus.ACTIVE);
        // So với giá trị đã lưu: DB lưu microsecond, còn object mới tạo có thể có nanosecond.
        assertThat(response.getCreatedAt()).isEqualTo(customers.findById(customer.getId()).orElseThrow().getCreatedAt());
        assertThat(response.getCreatedBy()).isEqualTo(customer.getCreatedBy());
    }

    @Test
    void deniesOtherCounselorEvenIfTheyCreatedTheCustomer() {
        User other = createUser("COUNSELOR");
        customer.setCreatedBy(other.getId());
        customers.saveAndFlush(customer);
        login(other, "CUSTOMERS.READ");
        assertNotFound(customer.getId());
    }

    @ParameterizedTest
    @ValueSource(strings = {"MANAGER", "SYSTEM_ADMIN"})
    void privilegedRoleWithReadAuthorityCanReadUnassignedCustomer(String roleCode) {
        customer.setAssignedTo(null);
        customers.saveAndFlush(customer);
        login(createUser(roleCode), "CUSTOMERS.READ");
        assertThat(service.getCustomerById(customer.getId()).getId()).isEqualTo(customer.getId());
    }

    @Test
    void unassignedCustomerIsHiddenFromCounselor() {
        customer.setAssignedTo(null);
        customers.saveAndFlush(customer);
        assertNotFound(customer.getId());
    }

    @Test
    void missingAuthorityIsDeniedEvenForAdmin() {
        login(createUser("SYSTEM_ADMIN"), "LEADS.CONVERT");
        assertThatThrownBy(() -> service.getCustomerById(customer.getId()))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void missingCustomerAndSoftDeletedPersonReturnSameNotFound() {
        assertNotFound(UUID.randomUUID());
        person.setDeletedAt(LocalDateTime.now(ZoneOffset.UTC));
        persons.saveAndFlush(person);
        assertNotFound(customer.getId());
    }

    @Test
    void blockedCustomerRemainsReadableWithoutContacts() {
        // BLOCKED chặn thao tác nghiệp vụ; vẫn cần xem được thông tin/lịch sử để xử lý.
        customer.setStatus(CustomerStatus.BLOCKED);
        customers.saveAndFlush(customer);
        var response = service.getCustomerById(customer.getId());
        assertThat(response.getStatus()).isEqualTo(CustomerStatus.BLOCKED);
        assertThat(response.getPhone()).isNull();
        assertThat(response.getEmail()).isNull();
        login(counselor, "CUSTOMERS.UPDATE");
        CustomerUpdateRequest request = currentUpdateRequest();
        request.setFullName("Không được đổi");
        assertThatThrownBy(() -> service.updateCustomer(customer.getId(), request)).isInstanceOfSatisfying(
                AppException.class, error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.ACCESS_DENIED));
    }

    @Test
    void listAppliesScopeAndSearchBeforeCountingAndPaging() {
        User other = createUser("COUNSELOR");
        Person otherPerson = persons.saveAndFlush(Person.builder().fullName("Người khác").build());
        customers.saveAndFlush(Customer.builder().personId(otherPerson.getId())
                .customerNumber("CUS-" + UUID.randomUUID()).assignedTo(other.getId()).build());
        contacts.createPhone(person, "0912345678");

        CustomerFilterRequest filter = new CustomerFilterRequest();
        filter.setSearch("0912345678");
        filter.setSize(1);
        var page = service.getCustomers(filter);
        assertThat(page.getTotalElements()).isEqualTo(1);
        assertThat(page.getContent()).extracting("id").containsExactly(customer.getId());
        filter.setSearch(null);
        assertThat(service.getCustomers(filter).getTotalElements()).isEqualTo(1);
        filter.setAssignedTo(other.getId());
        assertThat(service.getCustomers(filter).getTotalElements()).isZero();
    }

    @Test
    void managerCanFilterAndPageCustomers() {
        login(createUser("MANAGER"), "CUSTOMERS.READ");
        CustomerFilterRequest filter = new CustomerFilterRequest();
        filter.setStatus(CustomerStatus.ACTIVE);
        filter.setSearch(customer.getCustomerNumber());
        filter.setSortBy("customerNumber");
        filter.setSortDir("ASC");
        assertThat(service.getCustomers(filter).getContent()).extracting("id").containsExactly(customer.getId());
        filter.setSortBy("fullName");
        assertThatThrownBy(() -> service.getCustomers(filter)).isInstanceOfSatisfying(AppException.class,
                error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.INVALID_PARAMETER));
    }

    @Test
    void updateChangesPersonAndContactButKeepsOmittedFields() {
        login(counselor, "CUSTOMERS.READ", "CUSTOMERS.UPDATE");
        contacts.createPhone(person, "0912345678");
        var phone = contactRepository.findAllByPersonIdAndContactTypeOrderByPrimaryDescCreatedAtAscIdAsc(
                person.getId(), PersonContactType.PHONE).get(0);
        phone.setVerified(true);
        contactRepository.saveAndFlush(phone);
        CustomerUpdateRequest request = currentUpdateRequest();
        request.setFullName("  Nguyễn   Văn  An Mới ");
        request.setPhone("0987654321");
        request.setEmail("An@Example.com");
        var result = service.updateCustomer(customer.getId(), request);
        assertThat(result.getFullName()).isEqualTo("Nguyễn Văn An Mới");
        assertThat(result.getPhone()).isEqualTo("+84987654321");
        assertThat(result.getEmail()).isEqualTo("An@Example.com");
        assertThat(result.getStatus()).isEqualTo(CustomerStatus.ACTIVE);
        assertThat(result.getCustomerNumber()).isEqualTo(customer.getCustomerNumber());
        assertThat(contactRepository.findById(phone.getId()).orElseThrow().isVerified()).isFalse();
        assertThat(service.getCustomerById(customer.getId()).getFullName()).isEqualTo("Nguyễn Văn An Mới");
        CustomerFilterRequest filter = new CustomerFilterRequest();
        filter.setSearch("0987654321");
        assertThat(service.getCustomers(filter).getTotalElements()).isEqualTo(1);
    }

    @Test
    void counselorCannotChangeStatusOrAnotherCustomer() {
        login(counselor, "CUSTOMERS.UPDATE");
        CustomerUpdateRequest status = currentUpdateRequest();
        status.setStatus(CustomerStatus.BLOCKED);
        assertThatThrownBy(() -> service.updateCustomer(customer.getId(), status)).isInstanceOfSatisfying(
                AppException.class, error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.ACCESS_DENIED));
        assertThat(customers.findById(customer.getId()).orElseThrow().getStatus()).isEqualTo(CustomerStatus.ACTIVE);
        login(createUser("COUNSELOR"), "CUSTOMERS.UPDATE");
        CustomerUpdateRequest name = currentUpdateRequest();
        name.setFullName("Tên khác");
        assertThatThrownBy(() -> service.updateCustomer(customer.getId(), name)).isInstanceOfSatisfying(
                AppException.class, error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.CUSTOMER_NOT_FOUND));
        assertThat(persons.findById(person.getId()).orElseThrow().getFullName()).isEqualTo("Nguyễn Văn An");
    }

    @Test
    void managerChangesStatusAndInvalidPhoneDoesNotPersistName() {
        login(createUser("MANAGER"), "CUSTOMERS.UPDATE");
        CustomerUpdateRequest blocked = currentUpdateRequest();
        blocked.setStatus(CustomerStatus.BLOCKED);
        assertThat(service.updateCustomer(customer.getId(), blocked).getStatus()).isEqualTo(CustomerStatus.BLOCKED);
        CustomerUpdateRequest bad = currentUpdateRequest();
        bad.setFullName("Tên không được lưu");
        bad.setPhone("sai");
        assertThatThrownBy(() -> service.updateCustomer(customer.getId(), bad)).isInstanceOfSatisfying(
                AppException.class, error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.INVALID_PHONE));
        assertThat(persons.findById(person.getId()).orElseThrow().getFullName()).isEqualTo("Nguyễn Văn An");
    }

    @Test
    void counselorCannotMutatePersonSharedWithAnotherOpenLead() {
        User other = createUser("COUNSELOR");
        UUID pipelineId = UUID.randomUUID();
        UUID stageId = UUID.randomUUID();
        jdbc.update("insert into pipelines(id, code, name, entity_type, is_default, status, created_at, updated_at) " +
                "values (?, ?, 'Test', 'LEAD', false, 'ACTIVE', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
                pipelineId, pipelineId.toString());
        jdbc.update("insert into pipeline_stages(id, pipeline_id, code, name, order_index, category, " +
                "is_initial, is_terminal, status, created_at) " +
                "values (?, ?, 'NEW', 'New', 1, 'OPEN', true, false, 'ACTIVE', CURRENT_TIMESTAMP)",
                stageId, pipelineId);
        leads.saveAndFlush(Lead.builder().personId(person.getId()).pipelineId(pipelineId)
                .stageId(stageId).assignedTo(other.getId()).build());
        login(counselor, "CUSTOMERS.UPDATE");
        CustomerUpdateRequest request = currentUpdateRequest();
        request.setFullName("Tên bị chặn");
        assertThatThrownBy(() -> service.updateCustomer(customer.getId(), request)).isInstanceOfSatisfying(
                AppException.class, error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.ACCESS_DENIED));
        assertThat(persons.findById(person.getId()).orElseThrow().getFullName()).isEqualTo("Nguyễn Văn An");
    }

    // Mô phỏng form mới mở: giữ hai version đã đọc, không cập nhật lại khi submit.
    private CustomerUpdateRequest currentUpdateRequest() {
        CustomerUpdateRequest request = new CustomerUpdateRequest();
        request.setExpectedVersion(customers.findById(customer.getId()).orElseThrow().getVersion());
        request.setExpectedPersonVersion(persons.findById(person.getId()).orElseThrow().getVersion());
        return request;
    }

    private User createUser(String roleCode) {
        Role role = roles.findByCodeIgnoreCase(roleCode).orElseGet(() -> roles.saveAndFlush(
                Role.builder().code(roleCode).name(roleCode).build()));
        String username = UUID.randomUUID().toString();
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        return users.saveAndFlush(User.builder().username(username).email(username + "@test.local")
                .fullName("Test " + roleCode).passwordHash("test-only").role(role)
                .createdAt(now).updatedAt(now).build());
    }

    private void login(User actor, String... authorities) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(actor.getId().toString(), null,
                        Arrays.stream(authorities).map(SimpleGrantedAuthority::new).toList()));
    }

    private void assertNotFound(UUID id) {
        assertThatThrownBy(() -> service.getCustomerById(id)).isInstanceOfSatisfying(AppException.class,
                error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.CUSTOMER_NOT_FOUND));
    }
}
