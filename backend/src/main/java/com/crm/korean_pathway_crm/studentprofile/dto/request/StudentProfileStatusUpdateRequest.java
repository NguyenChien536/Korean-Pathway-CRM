package com.crm.korean_pathway_crm.studentprofile.dto.request;

import com.crm.korean_pathway_crm.studentprofile.enums.StudentProfileStatus;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class StudentProfileStatusUpdateRequest extends StudentProfileMutationRequest {
    // Trạng thái người dùng đang nhìn thấy trước khi gửi yêu cầu.
    @NotNull
    private StudentProfileStatus expectedStatus;

    @NotNull
    private StudentProfileStatus targetStatus;

    // Service yêu cầu có lý do khi tạm dừng, lý do tiếp tục là tùy chọn.
    @Size(max = 1000)
    private String reason;
}
