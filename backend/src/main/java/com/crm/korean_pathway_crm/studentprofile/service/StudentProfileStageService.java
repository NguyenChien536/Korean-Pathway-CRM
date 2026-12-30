package com.crm.korean_pathway_crm.studentprofile.service;

import com.crm.korean_pathway_crm.common.enums.CatalogStatus;
import com.crm.korean_pathway_crm.common.security.CurrentActorService;
import com.crm.korean_pathway_crm.customer.security.CustomerAccessPolicy;
import com.crm.korean_pathway_crm.exception.AppException;
import com.crm.korean_pathway_crm.exception.ErrorCode;
import com.crm.korean_pathway_crm.pipeline.entity.PipelineStage;
import com.crm.korean_pathway_crm.pipeline.entity.StageHistory;
import com.crm.korean_pathway_crm.pipeline.enums.PipelineEntityType;
import com.crm.korean_pathway_crm.pipeline.enums.PipelineStageCategory;
import com.crm.korean_pathway_crm.pipeline.repository.PipelineRepository;
import com.crm.korean_pathway_crm.pipeline.repository.PipelineStageRepository;
import com.crm.korean_pathway_crm.pipeline.repository.StageHistoryRepository;
import com.crm.korean_pathway_crm.studentprofile.dto.request.StudentProfileStageUpdateRequest;
import com.crm.korean_pathway_crm.studentprofile.dto.response.StudentProfileResponse;
import com.crm.korean_pathway_crm.studentprofile.dto.response.StudentProfileStageResponse;
import com.crm.korean_pathway_crm.studentprofile.entity.StudentProfile;
import com.crm.korean_pathway_crm.studentprofile.enums.StudentProfileStatus;
import com.crm.korean_pathway_crm.studentprofile.mapper.StudentProfileMapper;
import com.crm.korean_pathway_crm.studentprofile.mapper.StudentProfileStageMapper;
import com.crm.korean_pathway_crm.studentprofile.repository.StudentProfileRepository;
import com.crm.korean_pathway_crm.user.entity.User;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class StudentProfileStageService {
    private final StudentProfileRepository profileRepository;
    private final PipelineRepository pipelineRepository;
    private final PipelineStageRepository stageRepository;
    private final StageHistoryRepository historyRepository;
    private final CurrentActorService currentActorService;
    private final CustomerAccessPolicy accessPolicy;
    private final StudentProfileMapper profileMapper;
    private final StudentProfileStageMapper stageMapper;
    private final StudentProfileVersionPolicy versionPolicy;

    @Transactional(readOnly = true)
    @PreAuthorize("hasAuthority('PROFILES.READ')")
    public List<StudentProfileStageResponse> getAvailableStages(UUID profileId) {
        if (profileId == null) throw new AppException(ErrorCode.INVALID_REQUEST);
        User actor = currentActorService.requireCurrentActor();
        StudentProfile profile = profileRepository.findById(profileId)
                .orElseThrow(() -> new AppException(ErrorCode.PROFILE_NOT_FOUND));
        ensureAccessible(profile, actor);
        ensureActivePipeline(profile.getPipelineId());

        // Tra theo pipeline của hồ sơ để vẫn đúng khi quản trị đổi pipeline mặc định.
        return stageRepository.findByPipelineIdAndCategoryAndTerminalFalseAndStatusOrderByOrderIndexAsc(
                        profile.getPipelineId(), PipelineStageCategory.OPEN, CatalogStatus.ACTIVE)
                .stream().map(stageMapper::toResponse).toList();
    }

    @Transactional
    @PreAuthorize("hasAuthority('PROFILES.UPDATE')")
    public StudentProfileResponse updateStage(UUID profileId, StudentProfileStageUpdateRequest request) {
        if (profileId == null || request == null || request.getExpectedStageId() == null
                || request.getExpectedVersion() == null || request.getExpectedVersion() < 0
                || request.getTargetStageId() == null
                || (request.getReason() != null && request.getReason().length() > 1000)) {
            throw new AppException(ErrorCode.INVALID_REQUEST);
        }
        User actor = currentActorService.requireCurrentActor();
        // Khóa hàng đến hết transaction. Yêu cầu đến sau phải đọc stage sau khi lần trước đã commit.
        StudentProfile profile = profileRepository.findForStageUpdate(profileId)
                .orElseThrow(() -> new AppException(ErrorCode.PROFILE_NOT_FOUND));
        ensureAccessible(profile, actor);
        if (profile.getStatus() != StudentProfileStatus.OPEN) {
            throw new AppException(ErrorCode.PROFILE_NOT_MODIFIABLE);
        }
        ensureActivePipeline(profile.getPipelineId());
        versionPolicy.requireCurrent(profile, request.getExpectedVersion());
        if (!profile.getStageId().equals(request.getExpectedStageId())) {
            throw new AppException(ErrorCode.CONCURRENT_MODIFICATION);
        }
        PipelineStage target = stageRepository.findById(request.getTargetStageId())
                .orElseThrow(() -> new AppException(ErrorCode.PROFILE_STAGE_UNAVAILABLE));
        if (!profile.getPipelineId().equals(target.getPipelineId())
                || target.getStatus() != CatalogStatus.ACTIVE
                || target.getCategory() != PipelineStageCategory.OPEN || target.isTerminal()) {
            // Hoàn thành/hủy hồ sơ cần luồng riêng để đồng bộ status và closedAt.
            throw new AppException(ErrorCode.PROFILE_STAGE_UNAVAILABLE);
        }
        if (profile.getStageId().equals(target.getId())) {
            return profileMapper.toResponse(profile);
        }

        String reason = request.getReason() == null ? null : request.getReason().strip();
        historyRepository.save(StageHistory.builder()
                .pipelineId(profile.getPipelineId()).studentProfileId(profile.getId())
                .fromStageId(profile.getStageId()).toStageId(target.getId())
                .changedBy(actor.getId()).reason(reason == null || reason.isEmpty() ? null : reason).build());
        profile.setStageId(target.getId());
        profile.setUpdatedBy(actor.getId());
        // Flush cả thay đổi hồ sơ và history. Nếu ghi lỗi, transaction hoàn tác cả hai.
        profileRepository.saveAndFlush(profile);
        return profileMapper.toResponse(profile);
    }

    private void ensureAccessible(StudentProfile profile, User actor) {
        if (profile.getDeletedAt() != null
                || (!accessPolicy.canAccessAll(actor) && !actor.getId().equals(profile.getCounselorId()))) {
            throw new AppException(ErrorCode.PROFILE_NOT_FOUND);
        }
    }

    private void ensureActivePipeline(UUID pipelineId) {
        pipelineRepository.findById(pipelineId)
                .filter(pipeline -> pipeline.getEntityType() == PipelineEntityType.STUDENT_PROFILE
                        && pipeline.getStatus() == CatalogStatus.ACTIVE)
                .orElseThrow(() -> new AppException(ErrorCode.PROFILE_PIPELINE_UNAVAILABLE));
    }
}
