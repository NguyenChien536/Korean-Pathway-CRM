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
import com.crm.korean_pathway_crm.studentprofile.dto.request.StudentProfileStatusCompleteRequest;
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
    private final StudentProfileVersionPolicy versionPolicy;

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
            versionPolicy.requireCurrentOrImmediateRetry(profile, request.getExpectedVersion());
            return mapper.toResponse(profile);
        }
        versionPolicy.requireCurrent(profile, request.getExpectedVersion());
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
        // Chỉ nhận yêu cầu hủy từ màn hình đang hiển thị hồ sơ OPEN hoặc ON_HOLD.
        if (profileId == null
                || request == null
                || request.getExpectedVersion() == null || request.getExpectedVersion() < 0
                || request.getExpectedStatus() == null
                || !isOpenOrOnHold(request.getExpectedStatus())
                || request.getExpectedStageId() == null
                || request.getReason() == null
                || request.getReason().isBlank()
                || request.getReason().length() > 1000) {

            throw new AppException(ErrorCode.INVALID_REQUEST);
        }

        User actor = currentActorService.requireCurrentActor();
        // Dùng chung khóa với đổi stage và tạm dừng để các thao tác được xử lý lần lượt.
        StudentProfile profile = profileRepository.findForStageUpdate(profileId)
                .orElseThrow(() -> new AppException(ErrorCode.PROFILE_NOT_FOUND));

        ensureAccessible(profile, actor);

        // Kiểm tra scope trước khi trả kết quả cũ. Gửi lại không đổi lý do, ngày đóng hoặc history.
        if (profile.getStatus() == StudentProfileStatus.CANCELLED) {
            versionPolicy.requireCurrentOrImmediateRetry(profile, request.getExpectedVersion());
            return mapper.toResponse(profile);
        }

        // Hồ sơ đã hoàn tất cần được giữ nguyên để tra cứu lịch sử.
        if (!isOpenOrOnHold(profile.getStatus())) {
            throw new AppException(ErrorCode.PROFILE_CANCEL_NOT_ALLOWED);
        }

        String reason = request.getReason().strip();
        versionPolicy.requireCurrent(profile, request.getExpectedVersion());

        // Chỉ một trong hai giá trị thay đổi cũng cần người dùng xem lại trước khi hủy.
        // UUID phải so sánh theo giá trị vì object nhận từ request có thể là một instance khác.
        if (profile.getStatus() != request.getExpectedStatus()
                || !profile.getStageId().equals(request.getExpectedStageId())) {
            throw new AppException(ErrorCode.CONCURRENT_MODIFICATION);
        }

        // Kiểm tra pipeline mà hồ sơ đang sử dụng.
        pipelineRepository.findById(profile.getPipelineId())
                .filter(pipeline ->
                        pipeline.getEntityType() == PipelineEntityType.STUDENT_PROFILE
                                && pipeline.getStatus() == CatalogStatus.ACTIVE)
                .orElseThrow(() ->
                        new AppException(ErrorCode.PROFILE_PIPELINE_UNAVAILABLE));

        // Tìm stage hủy trong pipeline của hồ sơ, không lấy theo pipeline mặc định hiện tại.
        PipelineStage cancelledStage = stageRepository
                .findByPipelineIdAndCodeAndCategoryAndTerminalTrueAndStatus(
                        profile.getPipelineId(), "CANCELLED", PipelineStageCategory.LOST, CatalogStatus.ACTIVE)
                .orElseThrow(() -> new AppException(ErrorCode.PROFILE_CANCEL_STAGE_UNAVAILABLE));

        // Ghi giá trị cũ vào cả hai lịch sử trước khi thay đổi Profile.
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

        // Nếu bước ghi hoặc tạo response lỗi, transaction hoàn tác Profile và cả hai history.
        profileRepository.saveAndFlush(profile);
        return mapper.toResponse(profile);
    }

    @Transactional
    @PreAuthorize("hasAuthority('PROFILES.UPDATE')")
    public StudentProfileResponse complete(UUID profileId, StudentProfileStatusCompleteRequest request) {
        if (profileId == null || request == null || request.getExpectedStatus() != StudentProfileStatus.OPEN
                || request.getExpectedVersion() == null || request.getExpectedVersion() < 0
                || request.getExpectedStageId() == null
                || (request.getReason() != null && request.getReason().length() > 1000)) {
            throw new AppException(ErrorCode.INVALID_REQUEST);
        }

        User actor = currentActorService.requireCurrentActor();
        // Hoàn tất dùng cùng khóa với đổi stage, tạm dừng và hủy hồ sơ.
        StudentProfile profile = profileRepository.findForStageUpdate(profileId)
                .orElseThrow(() -> new AppException(ErrorCode.PROFILE_NOT_FOUND));
        ensureAccessible(profile, actor);

        // Gửi lại chỉ trả kết quả hiện có, không sửa ghi chú hoặc thời điểm hoàn tất.
        if (profile.getStatus() == StudentProfileStatus.COMPLETED) {
            versionPolicy.requireCurrentOrImmediateRetry(profile, request.getExpectedVersion());
            return mapper.toResponse(profile);
        }
        if (profile.getStatus() != StudentProfileStatus.OPEN) {
            throw new AppException(ErrorCode.PROFILE_COMPLETE_NOT_ALLOWED);
        }
        versionPolicy.requireCurrent(profile, request.getExpectedVersion());
        if (profile.getStatus() != request.getExpectedStatus()
                || !profile.getStageId().equals(request.getExpectedStageId())) {
            throw new AppException(ErrorCode.CONCURRENT_MODIFICATION);
        }
        // Tìm pipeline mà hồ sơ đang sử dụng. Pipeline đó phải dành cho hồ sơ du học và còn hoạt động.
        // Nếu không đáp ứng thì dừng thao tác.
        pipelineRepository.findById(profile.getPipelineId())
                .filter(pipeline -> pipeline.getEntityType() == PipelineEntityType.STUDENT_PROFILE
                        && pipeline.getStatus() == CatalogStatus.ACTIVE)
                .orElseThrow(() -> new AppException(ErrorCode.PROFILE_PIPELINE_UNAVAILABLE));
        // Trong pipeline của hồ sơ, tìm stage có mã DEPARTED,
        // thuộc nhóm kết thúc thành công, là stage kết thúc và còn hoạt động.
        PipelineStage departedStage = stageRepository.findByPipelineIdAndCodeAndCategoryAndTerminalTrueAndStatus(
                        profile.getPipelineId(), "DEPARTED", PipelineStageCategory.WON, CatalogStatus.ACTIVE)
                .orElseThrow(() -> new AppException(ErrorCode.PROFILE_COMPLETE_STAGE_UNAVAILABLE));

        String reason = request.getReason() == null ? null : request.getReason().strip();
        reason = reason == null || reason.isEmpty() ? null : reason;
        // Lưu trạng thái và stage cũ trước khi chuyển hồ sơ sang kết thúc thành công.
        // Ai đã chuyển trạng thái xử lý của hồ sơ từ gì sang gì, khi nào, với ghi chú nào?
        historyRepository.save(StudentProfileStatusHistory.builder()
                .studentProfileId(profile.getId()).fromStatus(profile.getStatus())
                .toStatus(StudentProfileStatus.COMPLETED).changedBy(actor.getId()).reason(reason).build());
        // Hồ sơ đã di chuyển từ bước nào sang bước nào trong quy trình?
        stageHistoryRepository.save(StageHistory.builder()
                .pipelineId(profile.getPipelineId()).studentProfileId(profile.getId())
                .fromStageId(profile.getStageId()).toStageId(departedStage.getId())
                .changedBy(actor.getId()).reason(reason).build());
        profile.setStatus(StudentProfileStatus.COMPLETED);
        profile.setStageId(departedStage.getId());
        // Đây là thời điểm nhân viên xác nhận trên hệ thống, không phải ngày bay thực tế.
        profile.setClosedAt(LocalDateTime.now(ZoneOffset.UTC));
        profile.setUpdatedBy(actor.getId());

        // Profile và hai lịch sử thuộc cùng transaction. Không thay đổi Customer hoặc khoản thu.
        profileRepository.saveAndFlush(profile);
        return mapper.toResponse(profile);
    }

    private void validateRequest(UUID profileId, StudentProfileStatusUpdateRequest request) {
        if (profileId == null || request == null || request.getExpectedStatus() == null
                || request.getExpectedVersion() == null || request.getExpectedVersion() < 0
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
