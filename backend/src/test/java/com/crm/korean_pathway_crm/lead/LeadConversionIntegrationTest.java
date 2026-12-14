package com.crm.korean_pathway_crm.lead;

import com.crm.korean_pathway_crm.exception.AppException;
import com.crm.korean_pathway_crm.customer.entity.Customer;
import com.crm.korean_pathway_crm.customer.repository.CustomerRepository;
import com.crm.korean_pathway_crm.customer.service.CustomerService;
import com.crm.korean_pathway_crm.contract.entity.Contract;
import com.crm.korean_pathway_crm.contract.enums.ContractStatus;
import com.crm.korean_pathway_crm.contract.repository.ContractRepository;
import com.crm.korean_pathway_crm.lead.entity.LeadConversion;
import com.crm.korean_pathway_crm.lead.repository.LeadConversionRepository;
import com.crm.korean_pathway_crm.lead.mapper.LeadConversionMapper;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import static org.mockito.Mockito.doThrow;
import static org.mockito.ArgumentMatchers.any;
import com.crm.korean_pathway_crm.exception.ErrorCode;
import com.crm.korean_pathway_crm.lead.dto.request.LeadConversionRequest;
import com.crm.korean_pathway_crm.lead.entity.Lead;
import com.crm.korean_pathway_crm.lead.enums.LeadStatus;
import com.crm.korean_pathway_crm.lead.repository.LeadRepository;
import com.crm.korean_pathway_crm.lead.service.LeadConversionService;
import com.crm.korean_pathway_crm.person.entity.Person;
import com.crm.korean_pathway_crm.person.repository.PersonRepository;
import com.crm.korean_pathway_crm.role.entity.Role;
import com.crm.korean_pathway_crm.role.repository.RoleRepository;
import com.crm.korean_pathway_crm.user.entity.User;
import com.crm.korean_pathway_crm.user.repository.UserRepository;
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

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(properties =
        "spring.datasource.url=jdbc:h2:mem:lead_conversion;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1")
@ActiveProfiles("test")
class LeadConversionIntegrationTest {
    @Autowired LeadConversionService service;
    @Autowired LeadRepository leads;
    @Autowired PersonRepository persons;
    @Autowired UserRepository users;
    @Autowired RoleRepository roles;
    @Autowired JdbcTemplate jdbc;
    @Autowired CustomerRepository customers;
    @Autowired CustomerService customerService;
    @Autowired ContractRepository contracts;
    @Autowired LeadConversionRepository conversions;
    @MockitoSpyBean LeadConversionMapper conversionMapper;
    private String contractNumber;
    private final LocalDateTime signedAt = LocalDateTime.of(2026, 1, 15, 2, 0);

    private UUID pipelineId;
    private UUID initialStageId;
    private UUID targetStageId;
    private User counselor;
    private Lead lead;

    @BeforeEach
    void setUp() {
        Role role = roles.findByCodeIgnoreCase("COUNSELOR").orElseGet(() -> roles.saveAndFlush(
                Role.builder().code("COUNSELOR").name("Counselor").build()));
        String username = UUID.randomUUID().toString();
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        counselor = users.saveAndFlush(User.builder().username(username).email(username + "@test.local")
                .fullName("Counselor").passwordHash("test-only").role(role)
                .createdAt(now).updatedAt(now).build());
        pipelineId = pipeline("LEAD", "ACTIVE");
        initialStageId = stage(pipelineId, "OPEN", "ACTIVE", false, 10);
        targetStageId = stage(pipelineId, "WON", "ACTIVE", true, 20);
        jdbc.update("update pipeline_stages set code = 'WON' where id = ?", targetStageId);
        contractNumber = "PAPER-" + UUID.randomUUID();
        Person person = persons.saveAndFlush(Person.builder().fullName("Nguyễn Văn An").build());
        lead = leads.saveAndFlush(Lead.builder().personId(person.getId()).pipelineId(pipelineId)
                .stageId(initialStageId).assignedTo(counselor.getId()).build());
        login("LEADS.CONVERT");
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }


    @Test
    void convertsWithSignedPaperContractAndPreservesPersonIdentity() {
        var response = service.convert(lead.getId(), request(contractNumber));
        assertThat(response.getLeadId()).isEqualTo(lead.getId());
        assertThat(response.getPersonId()).isEqualTo(lead.getPersonId());
        assertThat(response.getCustomerNumber()).startsWith("CUS-");
        assertThat(response.getContractNumber()).isEqualTo(contractNumber);
        assertThat(response.getConvertedBy()).isEqualTo(counselor.getId());
        assertThat(response.getContractSignedAt()).isEqualTo(signedAt);
        var customer = customers.findById(response.getCustomerId()).orElseThrow();
        var contract = contracts.findById(response.getContractId()).orElseThrow();
        assertThat(customer.getPersonId()).isEqualTo(lead.getPersonId());
        assertThat(customer.getCreatedBy()).isEqualTo(counselor.getId());
        assertThat(customer.getAssignedTo()).isEqualTo(counselor.getId());
        assertThat(contract.getStatus()).isEqualTo(ContractStatus.SIGNED);
        assertThat(contract.getCustomerId()).isEqualTo(customer.getId());
        assertThat(contract.getCreatedBy()).isEqualTo(counselor.getId());
        Lead stored = leads.findById(lead.getId()).orElseThrow();
        assertThat(stored.getStatus()).isEqualTo(LeadStatus.CONVERTED);
        assertThat(stored.getStageId()).isEqualTo(targetStageId);
        assertThat(stored.getConvertedAt()).isEqualTo(response.getConvertedAt());
        assertThat(historyCount()).isEqualTo(1);
        assertThat(statusHistoryCount()).isEqualTo(1);
        assertThat(jdbc.queryForObject("select from_status from lead_status_history where lead_id = ?",
                String.class, lead.getId())).isEqualTo("OPEN");

        // Dùng customerId trong kết quả convert để xem khách hàng ngay sau chuyển đổi.
        login("CUSTOMERS.READ");
        var detail = customerService.getCustomerById(response.getCustomerId());
        assertThat(detail.getPersonId()).isEqualTo(lead.getPersonId());
        assertThat(detail.getFullName()).isEqualTo("Nguyễn Văn An");
        assertThat(detail.getAssignedTo()).isEqualTo(counselor.getId());

        // Assignee của Customer đã được lưu riêng, không phụ thuộc vào Lead sau đó.
        stored.setAssignedTo(null);
        leads.saveAndFlush(stored);
        assertThat(customerService.getCustomerById(response.getCustomerId()).getAssignedTo())
                .isEqualTo(counselor.getId());
    }

    @Test
    void retryReturnsSameResultButChangedPayloadConflicts() {
        var first = service.convert(lead.getId(), request("  " + contractNumber + "  "));
        var again = service.convert(lead.getId(), request(contractNumber));
        assertThat(again).usingRecursiveComparison().isEqualTo(first);
        assertThat(jdbc.queryForObject("select count(*) from customers where person_id = ?",
                Integer.class, lead.getPersonId())).isEqualTo(1);
        assertThat(historyCount()).isEqualTo(1);
        assertError(() -> service.convert(lead.getId(), request(contractNumber + "-DIFFERENT")),
                ErrorCode.LEAD_CONVERSION_CONFLICT);
        var changedNotes = request(contractNumber);
        changedNotes.setNotes("Nội dung khác");
        assertError(() -> service.convert(lead.getId(), changedNotes), ErrorCode.LEAD_CONVERSION_CONFLICT);
        assertThat(statusHistoryCount()).isEqualTo(1);
    }

    @Test
    void counselorCannotConvertOrReplayOutsideAssignedScope() {
        lead.setAssignedTo(UUID.randomUUID());
        lead = leads.saveAndFlush(lead);
        assertError(() -> service.convert(lead.getId(), request(contractNumber)), ErrorCode.LEAD_NOT_FOUND);
        lead.setAssignedTo(counselor.getId());
        lead = leads.saveAndFlush(lead);
        service.convert(lead.getId(), request(contractNumber));
        Lead converted = leads.findById(lead.getId()).orElseThrow();
        converted.setAssignedTo(UUID.randomUUID());
        leads.saveAndFlush(converted);
        assertError(() -> service.convert(lead.getId(), request(contractNumber)), ErrorCode.LEAD_NOT_FOUND);
        assertThat(conversions.findByLeadId(lead.getId())).isPresent();
    }

    @Test
    void managerCanConvertAnUnassignedLead() {
        Role manager = roles.findByCodeIgnoreCase("MANAGER").orElseGet(() ->
                roles.saveAndFlush(Role.builder().code("MANAGER").name("Manager").build()));
        counselor.setRole(manager);
        users.saveAndFlush(counselor);
        lead.setAssignedTo(null);
        lead = leads.saveAndFlush(lead);
        assertThat(service.convert(lead.getId(), request(contractNumber)).getCustomerId()).isNotNull();
    }

    @Test
    void managerConversionKeepsOriginalCounselorAsCustomerAssignee() {
        Role role = roles.findByCodeIgnoreCase("MANAGER").orElseGet(() ->
                roles.saveAndFlush(Role.builder().code("MANAGER").name("Manager").build()));
        String username = UUID.randomUUID().toString();
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        User manager = users.saveAndFlush(User.builder().username(username).email(username + "@test.local")
                .fullName("Manager").passwordHash("test-only").role(role).createdAt(now).updatedAt(now).build());
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                manager.getId().toString(), null, java.util.List.of(new SimpleGrantedAuthority("LEADS.CONVERT"))));

        var converted = service.convert(lead.getId(), request(contractNumber));
        Customer customer = customers.findById(converted.getCustomerId()).orElseThrow();
        assertThat(customer.getAssignedTo()).isEqualTo(counselor.getId());
        assertThat(customer.getCreatedBy()).isEqualTo(manager.getId());
    }

    @Test
    void missingAuthorityAndInvalidSignedTimeCannotCreateCustomer() {
        login("LEADS.UPDATE");
        assertThatThrownBy(() -> service.convert(lead.getId(), request(contractNumber)))
                .isInstanceOf(AccessDeniedException.class);
        login("LEADS.CONVERT");
        var future = request(contractNumber);
        future.setContractSignedAt(LocalDateTime.now(ZoneOffset.UTC).plusDays(1));
        assertError(() -> service.convert(lead.getId(), future), ErrorCode.CONTRACT_SIGNED_AT_INVALID);
        assertNoWrites();
    }

    @Test
    void deletedOrClosedLeadAndDeletedPersonAreRejected() {
        lead.setStatus(LeadStatus.LOST);
        lead.setLostReason("Lý do");
        lead = leads.saveAndFlush(lead);
        assertError(() -> service.convert(lead.getId(), request(contractNumber)), ErrorCode.LEAD_NOT_MODIFIABLE);
        lead.setStatus(LeadStatus.OPEN);
        lead.setDeletedAt(LocalDateTime.now(ZoneOffset.UTC));
        lead = leads.saveAndFlush(lead);
        assertError(() -> service.convert(lead.getId(), request(contractNumber)), ErrorCode.LEAD_NOT_FOUND);
        lead.setDeletedAt(null);
        lead = leads.saveAndFlush(lead);
        Person person = persons.findById(lead.getPersonId()).orElseThrow();
        person.setDeletedAt(LocalDateTime.now(ZoneOffset.UTC));
        persons.saveAndFlush(person);
        assertError(() -> service.convert(lead.getId(), request(contractNumber)), ErrorCode.PERSON_NOT_FOUND);
        assertThat(customers.existsByPersonId(lead.getPersonId())).isFalse();
        assertThat(conversions.findByLeadId(lead.getId())).isEmpty();
    }

    @Test
    void existingCustomerIsNotDuplicated() {
        Customer existing = customers.saveAndFlush(Customer.builder().personId(lead.getPersonId())
                .customerNumber("EXISTING-" + UUID.randomUUID()).build());
        assertError(() -> service.convert(lead.getId(), request(contractNumber)), ErrorCode.PERSON_ALREADY_CUSTOMER);
        assertThat(customers.findById(existing.getId())).isPresent();
        assertThat(conversions.findByLeadId(lead.getId())).isEmpty();
        assertThat(contracts.existsByContractNumber(contractNumber)).isFalse();
        assertThat(leads.findById(lead.getId()).orElseThrow().getStatus()).isEqualTo(LeadStatus.OPEN);
    }

    @Test
    void missingWonStageAndInactivePipelineLeaveLeadOpen() {
        jdbc.update("update pipeline_stages set status = 'INACTIVE' where id = ?", targetStageId);
        assertError(() -> service.convert(lead.getId(), request(contractNumber)), ErrorCode.LEAD_CONVERSION_STAGE_UNAVAILABLE);
        jdbc.update("update pipeline_stages set status = 'ACTIVE' where id = ?", targetStageId);
        jdbc.update("update pipelines set status = 'INACTIVE' where id = ?", pipelineId);
        assertError(() -> service.convert(lead.getId(), request(contractNumber)), ErrorCode.LEAD_PIPELINE_UNAVAILABLE);
        assertNoWrites();
    }

    @Test
    void usedContractNumberIsRejectedBeforeWriting() {
        UUID otherPerson = persons.saveAndFlush(Person.builder().fullName("Người khác").build()).getId();
        Customer other = customers.saveAndFlush(Customer.builder().personId(otherPerson)
                .customerNumber("OTHER-" + UUID.randomUUID()).build());
        contracts.saveAndFlush(Contract.builder().customerId(other.getId()).contractNumber(contractNumber)
                .status(ContractStatus.SIGNED).signedAt(signedAt).build());
        assertError(() -> service.convert(lead.getId(), request(contractNumber)), ErrorCode.CONTRACT_NUMBER_ALREADY_EXISTS);
        assertThat(customers.existsByPersonId(lead.getPersonId())).isFalse();
        assertThat(conversions.findByLeadId(lead.getId())).isEmpty();
        assertThat(historyCount()).isZero();
    }

    @Test
    void exceptionAfterFlushRollsBackCustomerContractConversionAndHistories() {
        doThrow(new IllegalStateException("Giả lập lỗi dựng response")).when(conversionMapper)
                .toResponse(any(LeadConversion.class), any(Customer.class), any(Contract.class));
        assertThatThrownBy(() -> service.convert(lead.getId(), request(contractNumber)))
                .isInstanceOf(IllegalStateException.class);
        assertNoWrites();
    }

    @Test
    @org.junit.jupiter.api.Timeout(25)
    void concurrentRetriesProduceOnlyOneCustomerContractAndConversion() throws Exception {
        var executor = java.util.concurrent.Executors.newFixedThreadPool(2);
        var ready = new java.util.concurrent.CountDownLatch(2);
        try {
            java.util.List<java.util.concurrent.Future<UUID>> results = new java.util.ArrayList<>();
            for (int i = 0; i < 2; i++) {
                results.add(executor.submit(() -> {
                    login("LEADS.CONVERT");
                    ready.countDown();
                    try {
                        ready.await();
                        return service.convert(lead.getId(), request(contractNumber)).getConversionId();
                    } finally {
                        SecurityContextHolder.clearContext();
                    }
                }));
            }
            UUID first = results.get(0).get(15, java.util.concurrent.TimeUnit.SECONDS);
            UUID second = results.get(1).get(15, java.util.concurrent.TimeUnit.SECONDS);
            assertThat(first).isEqualTo(second);
            assertThat(jdbc.queryForObject("select count(*) from customers where person_id = ?",
                    Integer.class, lead.getPersonId())).isEqualTo(1);
            assertThat(jdbc.queryForObject("select count(*) from contracts where contract_number = ?",
                    Integer.class, contractNumber)).isEqualTo(1);
            assertThat(historyCount()).isEqualTo(1);
            assertThat(statusHistoryCount()).isEqualTo(1);
        } finally {
            executor.shutdownNow();
        }
    }

    private int statusHistoryCount() {
        return jdbc.queryForObject("select count(*) from lead_status_history where lead_id = ?", Integer.class, lead.getId());
    }

    private void assertNoWrites() {
        assertThat(customers.existsByPersonId(lead.getPersonId())).isFalse();
        assertThat(contracts.existsByContractNumber(contractNumber)).isFalse();
        assertThat(conversions.findByLeadId(lead.getId())).isEmpty();
        Lead stored = leads.findById(lead.getId()).orElseThrow();
        assertThat(stored.getStatus()).isEqualTo(LeadStatus.OPEN);
        assertThat(stored.getStageId()).isEqualTo(initialStageId);
        assertThat(stored.getConvertedAt()).isNull();
        assertThat(historyCount()).isZero();
        assertThat(statusHistoryCount()).isZero();
    }

    private void login(String... authorities) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(counselor.getId().toString(), null,
                        Arrays.stream(authorities).map(SimpleGrantedAuthority::new).toList()));
    }

    private int historyCount() {
        return jdbc.queryForObject("select count(*) from stage_history where lead_id = ?", Integer.class, lead.getId());
    }

    private UUID pipeline(String type, String status) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into pipelines (id, code, name, entity_type, is_default, status, created_at, updated_at)
                values (?, ?, 'Test', ?, false, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """, id, id.toString(), type, status);
        return id;
    }

    private UUID stage(UUID pipelineId, String category, String status, boolean terminal, int order) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into pipeline_stages (id, pipeline_id, code, name, order_index, category,
                    is_initial, is_terminal, status, created_at)
                values (?, ?, ?, 'Test', ?, ?, false, ?, ?, CURRENT_TIMESTAMP)
                """, id, pipelineId, id.toString(), order, category, terminal, status);
        return id;
    }

    private LeadConversionRequest request(String number) {
        LeadConversionRequest request = new LeadConversionRequest();
        request.setExpectedVersion(lead.getVersion());
        request.setContractNumber(number);
        request.setContractSignedAt(signedAt);
        request.setNotes("Đã đối chiếu hợp đồng giấy");
        return request;
    }

    private void assertError(Runnable action, ErrorCode expected) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(AppException.class,
                error -> assertThat(error.getErrorCode()).isEqualTo(expected));
    }
}
