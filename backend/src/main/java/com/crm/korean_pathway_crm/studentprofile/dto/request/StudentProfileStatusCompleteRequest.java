package com.crm.korean_pathway_crm.studentprofile.dto.request;

import com.crm.korean_pathway_crm.studentprofile.enums.StudentProfileStatus;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

import java.util.UUID;

@Getter
@Setter
public class StudentProfileStatusCompleteRequest extends StudentProfileMutationRequest {
    // Trạng thái và giai đoạn đang hiển thị khi nhân viên xác nhận đã hoàn tất hồ sơ.
    @NotNull
    private StudentProfileStatus expectedStatus;

    @NotNull
    private UUID expectedStageId;

    // Ghi chú hoàn tất không bắt buộc. Thời điểm đóng hồ sơ do server ghi nhận.
    @Size(max = 1000)
    private String reason;
}
