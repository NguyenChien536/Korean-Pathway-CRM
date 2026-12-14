package com.crm.korean_pathway_crm.lead.dto.request;

import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.Setter;

import java.util.UUID;

@Getter
@Setter
public class LeadStageUpdateRequest {
    // Phiên bản nhận từ màn hình đọc dữ liệu, không tự tăng ở client.
    @NotNull
    @PositiveOrZero
    private Long expectedVersion;

    @NotNull
    private UUID stageId;
}
