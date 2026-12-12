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
import com.crm.korean_pathway_crm.studentprofile.dto.request.StudentProfileStatusCancelRequest;
import com.crm.korean_pathway_crm.studentprofile.dto.request.StudentProfileStatusUpdateRequest;
import com.crm.korean_pathway_crm.studentprofile.dto.response.StudentProfileResponse;
import com.crm.korean_pathway_crm.studentprofile.entity.StudentProfile;
import com.crm.korean_pathway_crm.studentprofile.entity.StudentProfileStatusHistory;
import com.crm.korean_pathway_crm.studentprofile.enums.StudentProfileStatus;
import com.crm.korean_pathway_crm.studentprofile.mapper.StudentProfileMapper;
import com.crm.korean_pathway_crm.studentprofile.repository.StudentProfileRepository;
import com.crm.korean_pathway_crm.studentprofile.repository.StudentProfileStatusHistoryRepository;
import com.crm.korean_pathway_crm.user.entity.User;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class StudentProfileStatusService {
    private final StudentProfileRepository profileRepository;
    private final StudentProfileStatusHistoryRepository historyRepository;
    private final CurrentActorService currentActorService;
    private final CustomerAccessPolicy accessPolicy;
    private final StudentProfileMapper mapper;
    private final StageHistoryRepository stageHistoryRepository;
    private final PipelineRepository pipelineRepository;
    private final PipelineStageRepository stageRepository;

    @Transactional
    @PreAuthorize("hasAuthority('PROFILES.UPDATE')")
    public StudentProfileResponse updateStatus(UUID profileId, StudentProfileStatusUpdateRequest request) {
        validateRequest(profileId, request);
        User actor = currentActorService.requireCurrentActor();
        // Dùng chung khóa với API đổi stage để hai luồng không ghi đè trạng thái của nhau.
        StudentProfile profile = profileRepository.findForStageUpdate(profileId)
                .orElseThrow(() -> new AppException(ErrorCode.PROFILE_NOT_FOUND));
        ensureAccessible(profile, actor);

        // Hồ sơ đã kết thúc cần nghiệp vụ mở lại riêng. API này chỉ xử lý OPEN và ON_HOLD.
        if (!isOpenOrOnHold(profile.getStatus()) || !isOpenOrOnHold(request.getTargetStatus())
                || !isOpenOrOnHold(request.getExpectedStatus())) {
            throw new AppException(ErrorCode.PROFILE_STATUS_TRANSITION_NOT_ALLOWED);
        }
        String reason = request.getReason() == null ? null : request.getReason().strip();
        if (request.getTargetStatus() == StudentProfileStatus.ON_HOLD
                && (reason == null || reason.isEmpty())) {
            throw new AppException(ErrorCode.PROFILE_HOLD_REASON_REQUIRED);
        }

        // Đã đạt trạng thái đích thì trả thành công, kể cả request gửi lại sau khi phản hồi bị mất.
        // Đây là thao tác đặt trạng thái. Không tạo thêm history hoặc đổi audit khi không có thay đổi.
        if (profile.getStatus() == request.getTargetStatus()) {
            return mapper.toResponse(profile);
        }
        if (profile.getStatus() != request.getExpectedStatus()) {
            throw new AppException(ErrorCode.CONCURRENT_MODIFICATION);
        }

        historyRepository.save(StudentProfileStatusHistory.builder()
                .studentProfileId(profile.getId()).fromStatus(profile.getStatus())
                .toStatus(request.getTargetStatus()).changedBy(actor.getId())
                .reason(reason == null || reason.isEmpty() ? null : reason).build());
        profile.setStatus(request.getTargetStatus());
        profile.setClosedAt(null);
        profile.setUpdatedBy(actor.getId());
        // Giữ stage và openedAt để tiếp tục đúng công việc đang dở. Lỗi ghi sẽ rollback cả history.
        profileRepository.saveAndFlush(profile);
        return mapper.toResponse(profile);
    }

    @Transactional
    @PreAuthorize("hasAuthority('PROFILES.UPDATE')")
    public StudentProfileResponse cancel(UUID profileId, StudentProfileStatusCancelRequest request) {
        //Kiểm tra request. ID/request không được null, đủ trạng thái dự kiến, stage dự kiến và lý do hợp lệ.
        // Trạng thái dự kiến chỉ được là OPEN hoặc ON_HOLD.
        if (profileId == null
                || request == null
                || request.getExpectedStatus() == null
                || !isOpenOrOnHold(request.getExpectedStatus())
                || request.getExpectedStageId() == null
                || request.getReason() == null
                || request.getReason().isBlank()
                || request.getReason().length() > 1000) {

            throw new AppException(ErrorCode.INVALID_REQUEST);
        }

        User actor = currentActorService.requireCurrentActor();
        // Lấy Profile bằng findForStageUpdate(). Đây là hàm có khóa hàng mà API đổi stage và tạm dừng đang dùng.
        StudentProfile profile = profileRepository.findForStageUpdate(profileId)
                .orElseThrow(() -> new AppException(ErrorCode.PROFILE_NOT_FOUND));

        ensureAccessible(profile, actor);

        // Hồ sơ đã kết thúc cần nghiệp vụ mở lại riêng. API này chỉ xử lý Cancel.
        // Yêu cầu gửi lại sau khi đã hủy: trả kết quả hiện tại,
// không tạo thêm lịch sử hoặc sửa lý do hủy ban đầu.
        if (profile.getStatus() == StudentProfileStatus.CANCELLED) {
            return mapper.toResponse(profile);
        }

// Chỉ hủy hồ sơ đang xử lý hoặc đang tạm dừng.
        if (!isOpenOrOnHold(profile.getStatus())) {
            throw new AppException(ErrorCode.PROFILE_CANCEL_NOT_ALLOWED);
        }

        String reason = request.getReason().strip();

        //So sánh status và stage hiện tại với hai trường expected.... Khác thì trả CONCURRENT_MODIFICATION.
        if (profile.getStatus() != request.getExpectedStatus()
                && profile.getStageId() != request.getExpectedStageId()) {
            throw new AppException(ErrorCode.CONCURRENT_MODIFICATION);
        }

        // Kiểm tra pipeline mà hồ sơ đang sử dụng.
        pipelineRepository.findById(profile.getPipelineId())
                .filter(pipeline ->
                        pipeline.getEntityType() == PipelineEntityType.STUDENT_PROFILE
                                && pipeline.getStatus() == CatalogStatus.ACTIVE)
                .orElseThrow(() ->
                        new AppException(ErrorCode.PROFILE_PIPELINE_UNAVAILABLE));

// Tìm stage kết thúc do hủy trong chính pipeline của hồ sơ.
        PipelineStage cancelledStage =
                stageRepository
                        .findByPipelineIdAndCodeAndCategoryAndTerminalTrueAndStatus(
                                profile.getPipelineId(),
                                "CANCELLED",
                                PipelineStageCategory.LOST,
                                CatalogStatus.ACTIVE
                        )
                        .orElseThrow(() ->
                                new AppException(
                                        ErrorCode.PROFILE_CANCEL_STAGE_UNAVAILABLE
                                )
                        );

        historyRepository.save(
                StudentProfileStatusHistory.builder()
                        .studentProfileId(profile.getId())
                        .fromStatus(profile.getStatus())
                        .toStatus(StudentProfileStatus.CANCELLED)
                        .changedBy(actor.getId())
                        .reason(reason)
                        .build()
        );
        stageHistoryRepository.save(
                StageHistory.builder()
                        .pipelineId(profile.getPipelineId())
                        .studentProfileId(profile.getId())
                        .fromStageId(profile.getStageId())
                        .toStageId(cancelledStage.getId())
                        .changedBy(actor.getId())
                        .reason(reason)
                        .build()
        );
        profile.setStatus(StudentProfileStatus.CANCELLED);
        profile.setStageId(cancelledStage.getId());
        profile.setClosedAt(LocalDateTime.now(ZoneOffset.UTC));
        profile.setUpdatedBy(actor.getId());

        profileRepository.saveAndFlush(profile);
        return mapper.toResponse(profile);
    }

    private void validateRequest(UUID profileId, StudentProfileStatusUpdateRequest request) {
        if (profileId == null || request == null || request.getExpectedStatus() == null
                || request.getTargetStatus() == null
                || (request.getReason() != null && request.getReason().length() > 1000)) {
            throw new AppException(ErrorCode.INVALID_REQUEST);
        }
    }

    private void ensureAccessible(StudentProfile profile, User actor) {
        if (profile.getDeletedAt() != null
                || (!accessPolicy.canAccessAll(actor) && !actor.getId().equals(profile.getCounselorId()))) {
            throw new AppException(ErrorCode.PROFILE_NOT_FOUND);
        }
    }

    private boolean isOpenOrOnHold(StudentProfileStatus status) {
        return status == StudentProfileStatus.OPEN || status == StudentProfileStatus.ON_HOLD;
    }

}
