package com.crm.korean_pathway_crm.studentprofile.service;

import com.crm.korean_pathway_crm.common.enums.CatalogStatus;
import com.crm.korean_pathway_crm.common.dto.PageResponse;
import com.crm.korean_pathway_crm.common.security.CurrentActorService;
import com.crm.korean_pathway_crm.customer.entity.Customer;
import com.crm.korean_pathway_crm.customer.enums.CustomerStatus;
import com.crm.korean_pathway_crm.customer.repository.CustomerRepository;
import com.crm.korean_pathway_crm.customer.security.CustomerAccessPolicy;
import com.crm.korean_pathway_crm.exception.AppException;
import com.crm.korean_pathway_crm.exception.ErrorCode;
import com.crm.korean_pathway_crm.person.repository.PersonRepository;
import com.crm.korean_pathway_crm.pipeline.entity.Pipeline;
import com.crm.korean_pathway_crm.pipeline.entity.PipelineStage;
import com.crm.korean_pathway_crm.pipeline.entity.StageHistory;
import com.crm.korean_pathway_crm.pipeline.enums.PipelineEntityType;
import com.crm.korean_pathway_crm.pipeline.enums.PipelineStageCategory;
import com.crm.korean_pathway_crm.pipeline.repository.PipelineRepository;
import com.crm.korean_pathway_crm.pipeline.repository.PipelineStageRepository;
import com.crm.korean_pathway_crm.pipeline.repository.StageHistoryRepository;
import com.crm.korean_pathway_crm.studentprofile.dto.request.StudentProfileCreationRequest;
import com.crm.korean_pathway_crm.studentprofile.dto.request.StudentProfileFilterRequest;
import com.crm.korean_pathway_crm.studentprofile.specification.StudentProfileSpecification;
import com.crm.korean_pathway_crm.studentprofile.dto.response.StudentProfileResponse;
import com.crm.korean_pathway_crm.studentprofile.entity.StudentProfile;
import com.crm.korean_pathway_crm.studentprofile.entity.StudentProfileStatusHistory;
import com.crm.korean_pathway_crm.studentprofile.enums.StudentProfileStatus;
import com.crm.korean_pathway_crm.studentprofile.mapper.StudentProfileMapper;
import com.crm.korean_pathway_crm.studentprofile.repository.StudentProfileRepository;
import com.crm.korean_pathway_crm.studentprofile.repository.StudentProfileStatusHistoryRepository;
import com.crm.korean_pathway_crm.studentprofile.repository.VisaTypeRepository;
import com.crm.korean_pathway_crm.user.entity.User;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.util.StringUtils;

import java.util.Locale;
import java.util.UUID;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class StudentProfileService {
    private final StudentProfileRepository profileRepository;
    private final StudentProfileStatusHistoryRepository statusHistoryRepository;
    private final CustomerRepository customerRepository;
    private final PersonRepository personRepository;
    private final VisaTypeRepository visaTypeRepository;
    private final PipelineRepository pipelineRepository;
    private final PipelineStageRepository stageRepository;
    private final StageHistoryRepository stageHistoryRepository;
    private final CurrentActorService currentActorService;
    private final CustomerAccessPolicy customerAccessPolicy;
    private final StudentProfileMapper mapper;

    @Transactional(readOnly = true)
    @PreAuthorize("hasAuthority('PROFILES.READ')")
    public StudentProfileResponse getById(UUID id) {
        if (id == null) throw new AppException(ErrorCode.INVALID_REQUEST);
        User actor = currentActorService.requireCurrentActor();
        StudentProfile profile = profileRepository.findById(id)
                .filter(value -> value.getDeletedAt() == null)
                .filter(value -> customerAccessPolicy.canAccessAll(actor) || actor.getId().equals(value.getCounselorId()))
                .orElseThrow(() -> new AppException(ErrorCode.PROFILE_NOT_FOUND));
        return mapper.toResponse(profile);
    }

    @Transactional(readOnly = true)
    @PreAuthorize("hasAuthority('PROFILES.READ')")
    public PageResponse<StudentProfileResponse> getAll(StudentProfileFilterRequest request) {
        if (request == null || request.getPage() < 0 || request.getSize() < 1 || request.getSize() > 100
                || (request.getSearch() != null && request.getSearch().length() > 100)) {
            throw new AppException(ErrorCode.INVALID_PARAMETER);
        }
        User actor = currentActorService.requireCurrentActor();
        String field = StringUtils.hasText(request.getSortBy()) ? request.getSortBy().strip() : "openedAt";
        if (!Set.of("openedAt", "createdAt", "profileNumber", "status", "id").contains(field))
            throw new AppException(ErrorCode.INVALID_PARAMETER);
        Sort.Direction direction = Sort.Direction.DESC;
        if (StringUtils.hasText(request.getSortDir())) {
            try { direction = Sort.Direction.fromString(request.getSortDir().strip()); }
            catch (IllegalArgumentException error) { throw new AppException(ErrorCode.INVALID_PARAMETER); }
        }
        Sort sort = "id".equals(field) ? Sort.by(direction, field)
                : Sort.by(new Sort.Order(direction, field), Sort.Order.asc("id"));
        return PageResponse.of(profileRepository.findAll(
                StudentProfileSpecification.of(request, actor.getId(), customerAccessPolicy.canAccessAll(actor)),
                PageRequest.of(request.getPage(), request.getSize(), sort)).map(mapper::toResponse));
    }

    @Transactional
    @PreAuthorize("hasAuthority('PROFILES.CREATE')")
    public StudentProfileResponse create(StudentProfileCreationRequest request) {
        validateRequest(request);
        User actor = currentActorService.requireCurrentActor();
        // Khóa Customer để status và counselor không đổi giữa lúc kiểm tra và lúc tạo Profile.
        Customer customer = customerRepository.findForUpdate(request.getCustomerId())
                .orElseThrow(() -> new AppException(ErrorCode.CUSTOMER_NOT_FOUND));
        customerAccessPolicy.ensureAccessible(customer, actor);
        if (customer.getStatus() != CustomerStatus.ACTIVE) {
            throw new AppException(ErrorCode.CUSTOMER_NOT_ELIGIBLE_FOR_PROFILE);
        }
        if (personRepository.findById(customer.getPersonId())
                .filter(person -> person.getDeletedAt() == null).isEmpty()) {
            throw new AppException(ErrorCode.CUSTOMER_NOT_FOUND);
        }

        String visaCode = validateVisaType(request.getVisaTypeCode());
        Pipeline pipeline = pipelineRepository.findByEntityTypeAndDefaultPipelineTrueAndStatus(
                        PipelineEntityType.STUDENT_PROFILE, CatalogStatus.ACTIVE)
                .orElseThrow(() -> new AppException(ErrorCode.PROFILE_PIPELINE_NOT_CONFIGURED));
        PipelineStage initialStage = stageRepository.findByPipelineIdAndInitialTrueAndTerminalFalseAndCategoryAndStatus(
                        pipeline.getId(), PipelineStageCategory.OPEN, CatalogStatus.ACTIVE)
                .orElseThrow(() -> new AppException(ErrorCode.PROFILE_INITIAL_STAGE_NOT_CONFIGURED));

        StudentProfile profile = mapper.toEntity(request);
        profile.setCustomerId(customer.getId());
        profile.setProfileNumber("PRO-" + UUID.randomUUID());
        profile.setPipelineId(pipeline.getId());
        profile.setStageId(initialStage.getId());
        profile.setCounselorId(customer.getAssignedTo());
        profile.setTargetDegree(optionalText(profile.getTargetDegree()));
        profile.setTargetMajor(optionalText(profile.getTargetMajor()));
        profile.setTargetIntake(optionalText(profile.getTargetIntake()));
        profile.setVisaTypeCode(visaCode);
        profile.setStatus(StudentProfileStatus.OPEN);
        profile.setCurrencyCode("VND");
        profile.setCreatedBy(actor.getId());
        profile.setUpdatedBy(actor.getId());
        profileRepository.saveAndFlush(profile);

        // Tạo Profile và hai mốc lịch sử trong cùng transaction: lỗi ở bước sau sẽ rollback hết.
        statusHistoryRepository.save(StudentProfileStatusHistory.builder()
                .studentProfileId(profile.getId()).toStatus(StudentProfileStatus.OPEN)
                .changedBy(actor.getId()).build());
        stageHistoryRepository.save(StageHistory.builder().pipelineId(pipeline.getId())
                .studentProfileId(profile.getId()).toStageId(initialStage.getId())
                .changedBy(actor.getId()).build());
        return mapper.toResponse(profile);
    }

    private String validateVisaType(String rawCode) {
        if (rawCode == null) return null;
        String code = rawCode.strip().toUpperCase(Locale.ROOT);
        if (code.isEmpty() || code.length() > 30 || visaTypeRepository.findById(code)
                .filter(visa -> visa.getStatus() == CatalogStatus.ACTIVE).isEmpty()) {
            throw new AppException(ErrorCode.VISA_TYPE_UNAVAILABLE);
        }
        return code;
    }

    private void validateRequest(StudentProfileCreationRequest request) {
        if (request == null || request.getCustomerId() == null
                || tooLong(request.getTargetDegree(), 100)
                || tooLong(request.getTargetMajor(), 150)
                || tooLong(request.getTargetIntake(), 50)) {
            throw new AppException(ErrorCode.INVALID_REQUEST);
        }
    }

    private boolean tooLong(String value, int maxLength) {
        return value != null && value.length() > maxLength;
    }

    private String optionalText(String value) {
        if (value == null) return null;
        String trimmed = value.strip();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
