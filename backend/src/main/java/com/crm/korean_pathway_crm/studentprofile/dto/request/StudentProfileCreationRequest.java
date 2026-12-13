package com.crm.korean_pathway_crm.studentprofile.dto.request;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

import java.util.UUID;

@Getter
@Setter
public class StudentProfileCreationRequest {
    @NotNull
    private UUID customerId;

    @Size(max = 100)
    private String targetDegree;

    @Size(max = 150)
    private String targetMajor;

    @Size(max = 50)
    private String targetIntake;

    // Có thể chưa biết loại visa khi vừa mở hồ sơ. Nếu gửi thì phải là mã đang hoạt động.
    @Size(max = 30)
    private String visaTypeCode;
}
