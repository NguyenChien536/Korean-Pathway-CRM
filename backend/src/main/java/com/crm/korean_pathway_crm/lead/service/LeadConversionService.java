package com.crm.korean_pathway_crm.lead.service;

import com.crm.korean_pathway_crm.common.persistence.VersionChecks;
import com.crm.korean_pathway_crm.common.enums.CatalogStatus;
import com.crm.korean_pathway_crm.common.security.CurrentActorService;
import com.crm.korean_pathway_crm.contract.entity.Contract;
import com.crm.korean_pathway_crm.contract.enums.ContractStatus;
import com.crm.korean_pathway_crm.contract.repository.ContractRepository;
import com.crm.korean_pathway_crm.customer.entity.Customer;
import com.crm.korean_pathway_crm.customer.repository.CustomerRepository;
import com.crm.korean_pathway_crm.exception.AppException;
import com.crm.korean_pathway_crm.exception.ErrorCode;
import com.crm.korean_pathway_crm.lead.dto.request.LeadConversionRequest;
import com.crm.korean_pathway_crm.lead.dto.response.LeadConversionResponse;
import com.crm.korean_pathway_crm.lead.entity.Lead;
import com.crm.korean_pathway_crm.lead.entity.LeadConversion;
import com.crm.korean_pathway_crm.lead.entity.LeadStatusHistory;
import com.crm.korean_pathway_crm.lead.enums.LeadStatus;
import com.crm.korean_pathway_crm.lead.mapper.LeadConversionMapper;
import com.crm.korean_pathway_crm.lead.repository.LeadConversionRepository;
import com.crm.korean_pathway_crm.lead.event.LeadDashboardChanged;
import com.crm.korean_pathway_crm.lead.repository.LeadRepository;
import com.crm.korean_pathway_crm.lead.repository.LeadStatusHistoryRepository;
import com.crm.korean_pathway_crm.lead.security.LeadAccessPolicy;
import com.crm.korean_pathway_crm.person.repository.PersonRepository;
import com.crm.korean_pathway_crm.pipeline.entity.PipelineStage;
import com.crm.korean_pathway_crm.pipeline.entity.StageHistory;
import com.crm.korean_pathway_crm.pipeline.enums.PipelineEntityType;
import com.crm.korean_pathway_crm.pipeline.enums.PipelineStageCategory;
import com.crm.korean_pathway_crm.pipeline.repository.PipelineRepository;
import com.crm.korean_pathway_crm.pipeline.repository.PipelineStageRepository;
import com.crm.korean_pathway_crm.pipeline.repository.StageHistoryRepository;
import com.crm.korean_pathway_crm.user.entity.User;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class LeadConversionService {
    private final LeadRepository leadRepository;
    private final ApplicationEventPublisher events;
    private final PersonRepository personRepository;
    private final CustomerRepository customerRepository;
    private final ContractRepository contractRepository;
    private final LeadConversionRepository conversionRepository;
    private final PipelineRepository pipelineRepository;
    private final PipelineStageRepository stageRepository;
    private final StageHistoryRepository stageHistoryRepository;
    private final LeadStatusHistoryRepository statusHistoryRepository;
    private final CurrentActorService currentActorService;
    private final LeadAccessPolicy leadAccessPolicy;
    private final LeadConversionMapper conversionMapper;

    @Transactional
    @PreAuthorize("hasAuthority('LEADS.CONVERT')")
    public LeadConversionResponse convert(UUID leadId, LeadConversionRequest request) {
        if (request == null) throw new AppException(ErrorCode.INVALID_REQUEST);
        VersionChecks.requireValid(request.getExpectedVersion());
        validateRequest(leadId, request);
        String contractNumber = request.getContractNumber().strip();
        String notes = normalizeNotes(request.getNotes());
        // PostgreSQL lưu timestamp(6); chuẩn hóa trước để retry không lệch do phần nano giây.
        LocalDateTime signedAt = request.getContractSignedAt().truncatedTo(ChronoUnit.MICROS);
        User actor = currentActorService.requireCurrentActor();
        Lead lead = leadRepository.findForStageUpdate(leadId)
                .orElseThrow(() -> new AppException(ErrorCode.LEAD_NOT_FOUND));
        leadAccessPolicy.ensureAccessible(lead, actor);

        if (lead.getStatus() == LeadStatus.CONVERTED) {
            VersionChecks.requireCurrentOrImmediateRetry(lead.getVersion(), request.getExpectedVersion());
            // Kiểm tra quyền/scope trước khi trả kết quả cũ; không tạo thêm dữ liệu khi retry.
            return replayConversion(lead, contractNumber, signedAt, notes);
        }
        if (lead.getStatus() != LeadStatus.OPEN) {
            throw new AppException(ErrorCode.LEAD_NOT_MODIFIABLE);
        }

        VersionChecks.requireCurrent(lead.getVersion(), request.getExpectedVersion());

        // Khóa Person để các Lead khác nhau cùng Person không cùng tạo hai Customer.
        // UNIQUE(person_id) ở DB vẫn là ràng buộc cuối cùng nếu có luồng ghi khác.
        personRepository.findActiveForUpdate(lead.getPersonId())
                .orElseThrow(() -> new AppException(ErrorCode.PERSON_NOT_FOUND));
        if (customerRepository.existsByPersonId(lead.getPersonId())) {
            throw new AppException(ErrorCode.PERSON_ALREADY_CUSTOMER);
        }
        PipelineStage wonStage = requireWonStage(lead.getPipelineId());
        if (contractRepository.existsByContractNumber(contractNumber)) {
            throw new AppException(ErrorCode.CONTRACT_NUMBER_ALREADY_EXISTS);
        }

        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
        // Mã dựa trên UUID, không dùng count/max + 1 vì có thể trùng khi chạy đồng thời.
        Customer customer = customerRepository.saveAndFlush(Customer.builder()
                .personId(lead.getPersonId()).customerNumber("CUS-" + UUID.randomUUID())
                .assignedTo(lead.getAssignedTo())
                .becameCustomerAt(now).createdBy(actor.getId()).updatedBy(actor.getId()).build());

        // Ghi nhận hợp đồng giấy đã ký theo xác nhận của người có quyền.
        // Đây không phải chữ ký điện tử hoặc việc backend tự xác minh chữ ký ngoài đời.
        Contract contract = contractRepository.saveAndFlush(Contract.builder()
                .customerId(customer.getId()).contractNumber(contractNumber)
                .status(ContractStatus.SIGNED).signedAt(signedAt).notes(notes)
                .createdBy(actor.getId()).updatedBy(actor.getId()).build());
        LeadConversion conversion = conversionRepository.save(LeadConversion.builder()
                .leadId(lead.getId()).customerId(customer.getId()).contractId(contract.getId())
                .convertedBy(actor.getId()).convertedAt(now).conversionNotes(notes).build());

        // Lấy dữ liệu cũ trước khi đổi Lead để lịch sử ghi OPEN -> CONVERTED chính xác.
        statusHistoryRepository.save(LeadStatusHistory.builder().leadId(lead.getId())
                .fromStatus(lead.getStatus()).toStatus(LeadStatus.CONVERTED)
                .changedBy(actor.getId()).reason(notes).build());
        stageHistoryRepository.save(StageHistory.builder().pipelineId(lead.getPipelineId())
                .leadId(lead.getId()).fromStageId(lead.getStageId()).toStageId(wonStage.getId())
                .changedBy(actor.getId()).reason(notes).build());
        lead.setStatus(LeadStatus.CONVERTED);
        lead.setStageId(wonStage.getId());
        lead.setConvertedAt(now);
        lead.setLostReason(null);
        lead.setUpdatedBy(actor);
        leadRepository.saveAndFlush(lead);
        events.publishEvent(new LeadDashboardChanged());
        return conversionMapper.toResponse(conversion, customer, contract);
    }

    private PipelineStage requireWonStage(UUID pipelineId) {
        pipelineRepository.findById(pipelineId)
                .filter(pipeline -> pipeline.getEntityType() == PipelineEntityType.LEAD
                        && pipeline.getStatus() == CatalogStatus.ACTIVE)
                .orElseThrow(() -> new AppException(ErrorCode.LEAD_PIPELINE_UNAVAILABLE));
        return stageRepository.findByPipelineIdAndCodeAndCategoryAndTerminalTrueAndStatus(
                        pipelineId, "WON", PipelineStageCategory.WON, CatalogStatus.ACTIVE)
                .orElseThrow(() -> new AppException(ErrorCode.LEAD_CONVERSION_STAGE_UNAVAILABLE));
    }

    private LeadConversionResponse replayConversion(Lead lead, String number, LocalDateTime signedAt, String notes) {
        LeadConversion conversion = conversionRepository.findByLeadId(lead.getId())
                .orElseThrow(() -> new AppException(ErrorCode.LEAD_CONVERSION_CONFLICT));
        if (conversion.getContractId() == null) {
            // Conversion cũ chưa có hợp đồng liên kết cần được đối soát riêng.
            throw new AppException(ErrorCode.LEAD_CONVERSION_CONFLICT);
        }
        Contract contract = contractRepository.findById(conversion.getContractId())
                .orElseThrow(() -> new AppException(ErrorCode.LEAD_CONVERSION_CONFLICT));
        Customer customer = customerRepository.findById(conversion.getCustomerId())
                .orElseThrow(() -> new AppException(ErrorCode.LEAD_CONVERSION_CONFLICT));
        if (!number.equals(contract.getContractNumber()) || !signedAt.equals(contract.getSignedAt())
                || !Objects.equals(notes, conversion.getConversionNotes())) {
            throw new AppException(ErrorCode.LEAD_CONVERSION_CONFLICT);
        }
        return conversionMapper.toResponse(conversion, customer, contract);
    }

    private void validateRequest(UUID leadId, LeadConversionRequest request) {
        if (leadId == null || request.getContractNumber() == null
                || request.getContractNumber().isBlank() || request.getContractNumber().length() > 80
                || request.getContractSignedAt() == null
                || (request.getNotes() != null && request.getNotes().length() > 1000)) {
            throw new AppException(ErrorCode.INVALID_REQUEST);
        }
        if (request.getContractSignedAt().isAfter(LocalDateTime.now(ZoneOffset.UTC))) {
            throw new AppException(ErrorCode.CONTRACT_SIGNED_AT_INVALID);
        }
    }

    private String normalizeNotes(String notes) {
        return notes == null || notes.isBlank() ? null : notes.strip();
    }
}
