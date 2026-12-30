package com.crm.korean_pathway_crm.studentprofile.dto.request;

import com.crm.korean_pathway_crm.studentprofile.enums.StudentProfileStatus;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

import java.util.UUID;

@Getter
@Setter
public class StudentProfileStatusCancelRequest extends StudentProfileMutationRequest {
    // Trạng thái người dùng đang nhìn thấy trước khi gửi yêu cầu.
    @NotNull
    private StudentProfileStatus expectedStatus;

    // Giai đoạn mà người dùng đang nhìn thấy khi xác nhận hủy.
    @NotNull
    private UUID expectedStageId;

    // Bắt buộc nhập lý do hủy hồ sơ để lưu lịch sử.
    @NotBlank
    @Size(max = 1000)
    private String reason;
}
