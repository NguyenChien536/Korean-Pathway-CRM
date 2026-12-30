package com.crm.korean_pathway_crm.integration.service;

import com.crm.korean_pathway_crm.activity.entity.Activity;
import com.crm.korean_pathway_crm.activity.enums.ActivityType;
import com.crm.korean_pathway_crm.activity.repository.ActivityRepository;
import com.crm.korean_pathway_crm.customer.entity.Customer;
import com.crm.korean_pathway_crm.customer.repository.CustomerRepository;
import com.crm.korean_pathway_crm.exception.AppException;
import com.crm.korean_pathway_crm.integration.enums.WorkerOutcome;
import com.crm.korean_pathway_crm.integration.repository.IntegrationEventRepository;
import com.crm.korean_pathway_crm.integration.repository.IntegrationEventRepository.Claim;
import com.crm.korean_pathway_crm.integration.repository.IntegrationEventRepository.MockEvent;
import com.crm.korean_pathway_crm.lead.entity.Lead;
import com.crm.korean_pathway_crm.lead.enums.LeadStatus;
import com.crm.korean_pathway_crm.lead.event.LeadDashboardChanged;
import com.crm.korean_pathway_crm.lead.repository.LeadRepository;
import com.crm.korean_pathway_crm.lead.service.LeadCatalogService;
import com.crm.korean_pathway_crm.lead.service.LeadNames;
import com.crm.korean_pathway_crm.person.dto.request.PersonCreationRequest;
import com.crm.korean_pathway_crm.person.entity.Person;
import com.crm.korean_pathway_crm.person.entity.PersonContact;
import com.crm.korean_pathway_crm.person.service.PersonContactService;
import com.crm.korean_pathway_crm.person.service.PersonService;
import com.crm.korean_pathway_crm.person.service.PhoneNormalizer;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class MockLeadEventProcessor {
    private final IntegrationEventRepository inbox;
    private final PersonService persons;
    private final PersonContactService contacts;
    private final PhoneNormalizer phoneNormalizer;
    private final LeadRepository leads;
    private final CustomerRepository customers;
    private final LeadCatalogService catalog;
    private final ActivityRepository activities;
    private final ApplicationEventPublisher events;

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ProcessingResult process(Claim claim) {
        // Giữ khóa event đến lúc commit. Attempt cũ mất quyền ghi khi event đã được lấy lại.
        MockEvent event = inbox.lockClaimedEvent(claim).orElse(null);
        if (event == null) {
            return new ProcessingResult(WorkerOutcome.STALE, null);
        }

        String fullName;
        String phone;
        try {
            fullName = LeadNames.normalizeRequiredName(event.fullName());
            phone = phoneNormalizer.normalize(event.phone());
        } catch (AppException exception) {
            return finish(claim, event, null, null, "INVALID_CONTACT");
        }

        contacts.lockPhoneForLeadIntake(phone);
        List<Person> samePhone = contacts.findByPhone(phone).stream()
                .map(PersonContact::getPerson)
                .filter(person -> person.getDeletedAt() == null)
                .distinct()
                .toList();
        if (samePhone.isEmpty()) {
            UUID leadId = createUnassignedLead(null, fullName, phone);
            return finish(claim, event, leadId, null, null);
        }

        String nameForMatch = LeadNames.normalizeNameForMatch(fullName);
        List<Person> matching = samePhone.stream()
                .filter(person -> LeadNames.normalizeNameForMatch(person.getFullName()).equals(nameForMatch))
                .toList();
        if (matching.size() != 1) {
            return finish(claim, event, null, null, matching.isEmpty() ? "SHARED_PHONE" : "AMBIGUOUS_PERSON");
        }

        UUID personId = matching.get(0).getId();
        // Khóa cùng dòng với phân công/chuyển đổi Lead. Sau khi chờ khóa mới kiểm tra Customer.
        Lead openLead = leads.findByPersonIdAndStatusAndDeletedAtIsNull(personId, LeadStatus.OPEN).orElse(null);
        Customer customer = customers.findByPersonId(personId).orElse(null);
        if (customer != null) {
            UUID activityId = saveInquiry(event, null, customer.getId(), customer.getAssignedTo());
            return finish(claim, event, null, activityId, null);
        }
        if (openLead != null) {
            UUID activityId = saveInquiry(event, openLead.getId(), null, openLead.getAssignedTo());
            return finish(claim, event, openLead.getId(), activityId, null);
        }
        if (leads.existsByPersonIdAndDeletedAtIsNull(personId)) {
            return finish(claim, event, null, null, "PREVIOUS_LEAD_CLOSED");
        }
        UUID leadId = createUnassignedLead(personId, fullName, phone);
        return finish(claim, event, leadId, null, null);
    }

    private ProcessingResult finish(Claim claim, MockEvent event, UUID leadId, UUID activityId, String reviewReason) {
        LocalDateTime processedAt = inbox.finish(claim, leadId, activityId, reviewReason);
        WorkerOutcome outcome = reviewReason == null ? WorkerOutcome.DONE : WorkerOutcome.REVIEW;
        return new ProcessingResult(outcome, Duration.between(event.receivedAt(), processedAt));
    }

    private UUID createUnassignedLead(UUID personId, String fullName, String phone) {
        LeadCatalogService.InitialLeadStage stage = catalog.resolveInitialLeadStage();
        UUID sourceId = catalog.resolveActiveSourceIdByCode("MOCK_WEBHOOK");
        if (personId == null) {
            // Worker tự động có dấu vết ở integration_events và source của Lead.
            Person person = persons.create(PersonCreationRequest.builder().fullName(fullName).build(), null);
            contacts.createPhone(person, phone);
            personId = person.getId();
        }
        Lead lead = leads.saveAndFlush(Lead.builder()
                .personId(personId)
                .sourceId(sourceId)
                .pipelineId(stage.pipelineId())
                .stageId(stage.stageId())
                .build());
        events.publishEvent(new LeadDashboardChanged());
        return lead.getId();
    }

    private UUID saveInquiry(MockEvent event, UUID leadId, UUID customerId, UUID ownerId) {
        return activities.saveAndFlush(Activity.builder()
                .leadId(leadId)
                .customerId(customerId)
                .ownerId(ownerId)
                .activityType(ActivityType.NOTE)
                .summary("Khách gửi lại form quan tâm qua webhook mô phỏng.")
                .occurredAt(event.receivedAt())
                .build()).getId();
    }

    public record ProcessingResult(WorkerOutcome outcome, Duration endToEnd) {
    }
}
