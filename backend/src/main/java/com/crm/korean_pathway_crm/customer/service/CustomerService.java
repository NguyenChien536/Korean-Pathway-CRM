package com.crm.korean_pathway_crm.customer.service;

import com.crm.korean_pathway_crm.common.persistence.VersionChecks;
import com.crm.korean_pathway_crm.common.security.CurrentActorService;
import com.crm.korean_pathway_crm.customer.dto.response.CustomerResponse;
import com.crm.korean_pathway_crm.customer.dto.request.CustomerFilterRequest;
import com.crm.korean_pathway_crm.customer.dto.request.CustomerUpdateRequest;
import com.crm.korean_pathway_crm.customer.specification.CustomerSpecification;
import com.crm.korean_pathway_crm.common.dto.PageResponse;
import com.crm.korean_pathway_crm.customer.entity.Customer;
import com.crm.korean_pathway_crm.customer.enums.CustomerStatus;
import com.crm.korean_pathway_crm.customer.mapper.CustomerMapper;
import com.crm.korean_pathway_crm.customer.repository.CustomerRepository;
import com.crm.korean_pathway_crm.customer.security.CustomerAccessPolicy;
import com.crm.korean_pathway_crm.exception.AppException;
import com.crm.korean_pathway_crm.exception.ErrorCode;
import com.crm.korean_pathway_crm.person.entity.Person;
import com.crm.korean_pathway_crm.person.entity.PersonContact;
import com.crm.korean_pathway_crm.person.enums.PersonContactType;
import com.crm.korean_pathway_crm.person.repository.PersonRepository;
import com.crm.korean_pathway_crm.person.service.PersonContactService;
import com.crm.korean_pathway_crm.lead.repository.LeadRepository;
import com.crm.korean_pathway_crm.user.entity.User;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.util.StringUtils;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class CustomerService {
    private static final Map<String, String> SORT_FIELDS = Map.of(
            "becameCustomerAt", "becameCustomerAt", "createdAt", "createdAt",
            "customerNumber", "customerNumber", "status", "status", "id", "id");
    private final CustomerRepository customerRepository;
    private final PersonRepository personRepository;
    private final PersonContactService personContactService;
    private final CurrentActorService currentActorService;
    private final CustomerAccessPolicy customerAccessPolicy;
    private final CustomerMapper customerMapper;
    private final LeadRepository leadRepository;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    @PreAuthorize("hasAuthority('CUSTOMERS.READ')")
    public PageResponse<CustomerResponse> getCustomers(CustomerFilterRequest request) {
        if (request == null || request.getPage() < 0 || request.getSize() < 1 || request.getSize() > 100
                || (request.getSearch() != null && request.getSearch().length() > 100)) {
            throw new AppException(ErrorCode.INVALID_PARAMETER);
        }
        User actor = currentActorService.requireCurrentActor();
        String sortBy = StringUtils.hasText(request.getSortBy()) ? request.getSortBy().strip() : "becameCustomerAt";
        String field = SORT_FIELDS.get(sortBy);
        if (field == null) throw new AppException(ErrorCode.INVALID_PARAMETER);
        Sort.Direction direction = Sort.Direction.DESC;
        if (StringUtils.hasText(request.getSortDir())) {
            try {
                direction = Sort.Direction.fromString(request.getSortDir().strip());
            } catch (IllegalArgumentException error) {
                throw new AppException(ErrorCode.INVALID_PARAMETER);
            }
        }
        Sort sort = "id".equals(field) ? Sort.by(direction, field)
                : Sort.by(new Sort.Order(direction, field), Sort.Order.asc("id"));
        Page<Customer> page = customerRepository.findAll(
                CustomerSpecification.of(request, actor.getId(), customerAccessPolicy.canAccessAll(actor)),
                PageRequest.of(request.getPage(), request.getSize(), sort));

        // Nạp Person/Contact theo trang để tránh mỗi Customer lại phát sinh nhiều truy vấn.
        List<UUID> personIds = page.getContent().stream().map(Customer::getPersonId).distinct().toList();
        Map<UUID, Person> persons = new HashMap<>();
        Map<UUID, String> phones = new HashMap<>();
        Map<UUID, String> emails = new HashMap<>();
        if (!personIds.isEmpty()) {
            for (Person person : personRepository.findAllById(personIds)) {
                if (person.getDeletedAt() == null) persons.put(person.getId(), person);
            }
            for (PersonContact contact : personContactService.findPhonesAndEmailsForPersons(personIds)) {
                UUID personId = contact.getPerson().getId();
                if (contact.getContactType() == PersonContactType.PHONE) {
                    phones.putIfAbsent(personId, contact.getNormalizedValue());
                } else if (contact.getContactType() == PersonContactType.EMAIL) {
                    emails.putIfAbsent(personId, contact.getValue());
                }
            }
        }
        return PageResponse.of(page.map(customer -> {
            Person person = persons.get(customer.getPersonId());
            if (person == null) throw new AppException(ErrorCode.CUSTOMER_NOT_FOUND);
            return customerMapper.toCustomerResponse(customer, person,
                    phones.get(person.getId()), emails.get(person.getId()));
        }));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    @PreAuthorize("hasAuthority('CUSTOMERS.READ')")
    public CustomerResponse getCustomerById(UUID customerId) {
        if (customerId == null) {
            throw new AppException(ErrorCode.INVALID_REQUEST);
        }
        User actor = currentActorService.requireCurrentActor();
        Customer customer = customerRepository.findById(customerId)
                .orElseThrow(() -> new AppException(ErrorCode.CUSTOMER_NOT_FOUND));

        // Có quyền gọi API chưa đồng nghĩa với được đọc mọi Customer.
        // Kiểm tra phạm vi trước khi lấy tên và các thông tin liên hệ cá nhân.
        customerAccessPolicy.ensureAccessible(customer, actor);
        Person person = personRepository.findById(customer.getPersonId())
                .filter(value -> value.getDeletedAt() == null)
                .orElseThrow(() -> new AppException(ErrorCode.CUSTOMER_NOT_FOUND));

        // Dùng thông tin Person hiện tại; không sao chép tên/phone/email sang Customer.
        String phone = personContactService.findFirstValue(person.getId(), PersonContactType.PHONE);
        String email = personContactService.findFirstValue(person.getId(), PersonContactType.EMAIL);
        return customerMapper.toCustomerResponse(customer, person, phone, email);
    }

    @Transactional
    @PreAuthorize("hasAuthority('CUSTOMERS.UPDATE')")
    public CustomerResponse updateCustomer(UUID customerId, CustomerUpdateRequest request) {
        if (request == null) throw new AppException(ErrorCode.INVALID_REQUEST);
        VersionChecks.requireValid(request.getExpectedVersion());
        if (customerId == null || (request.getFullName() == null
                && request.getPhone() == null && request.getEmail() == null && request.getStatus() == null)) {
            throw new AppException(ErrorCode.INVALID_REQUEST);
        }
        VersionChecks.requireValid(request.getExpectedPersonVersion());
        User actor = currentActorService.requireCurrentActor();
        Customer customer = customerRepository.findForUpdate(customerId)
                .orElseThrow(() -> new AppException(ErrorCode.CUSTOMER_NOT_FOUND));
        customerAccessPolicy.ensureAccessible(customer, actor);
        VersionChecks.requireCurrent(customer.getVersion(), request.getExpectedVersion());
        if (customer.getStatus() == CustomerStatus.BLOCKED
                && !customerAccessPolicy.canAccessAll(actor)) {
            throw new AppException(ErrorCode.ACCESS_DENIED);
        }
        Person person = personRepository.findActiveForUpdate(customer.getPersonId())
                .orElseThrow(() -> new AppException(ErrorCode.CUSTOMER_NOT_FOUND));
        VersionChecks.requireCurrent(person.getVersion(), request.getExpectedPersonVersion());

        if (!customerAccessPolicy.canAccessAll(actor)
                && (request.getFullName() != null || request.getPhone() != null || request.getEmail() != null)
                && leadRepository.hasOpenLeadOutsideScope(person.getId(), actor.getId())) {
            throw new AppException(ErrorCode.ACCESS_DENIED);
        }

        if (request.getStatus() != null && request.getStatus() != customer.getStatus()) {
            if (!customerAccessPolicy.canAccessAll(actor)) throw new AppException(ErrorCode.ACCESS_DENIED);
            customer.setStatus(request.getStatus());
        }
        // Person được dùng chung với Lead; mọi thay đổi contact cũng phải tiến version của Person.
        if (request.getFullName() != null || request.getPhone() != null || request.getEmail() != null) {
            person.setUpdatedBy(actor);
        }
        if (request.getFullName() != null) {
            String name = request.getFullName().strip().replaceAll("\\s+", " ");
            if (name.length() < 2 || name.length() > 200) throw new AppException(ErrorCode.INVALID_REQUEST);
            person.setFullName(name);
            person.setUpdatedBy(actor);
        }
        if (request.getPhone() != null) {
            personContactService.updatePreferredContact(person, PersonContactType.PHONE, request.getPhone());
        }
        if (request.getEmail() != null) {
            personContactService.updatePreferredContact(person, PersonContactType.EMAIL, request.getEmail());
        }
        customer.setUpdatedBy(actor.getId());
        customer.setUpdatedAt(java.time.LocalDateTime.now(java.time.ZoneOffset.UTC));
        customerRepository.saveAndFlush(customer);
        personRepository.flush();
        return customerMapper.toCustomerResponse(customer, person,
                personContactService.findFirstValue(person.getId(), PersonContactType.PHONE),
                personContactService.findFirstValue(person.getId(), PersonContactType.EMAIL));
    }
}
