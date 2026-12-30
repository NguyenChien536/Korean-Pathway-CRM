package com.crm.korean_pathway_crm.studentprofile.dto.request;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public abstract class StudentProfileMutationRequest {
    // UI gửi lại version nhận từ GET Profile. Không tự tăng version ở client.
    @NotNull
    @PositiveOrZero
    private Long expectedVersion;
}
