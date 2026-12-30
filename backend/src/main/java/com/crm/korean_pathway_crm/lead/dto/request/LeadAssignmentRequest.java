package com.crm.korean_pathway_crm.lead.dto.request;

import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.NotNull;
import lombok.*;
import lombok.experimental.FieldDefaults;

import java.util.UUID;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@FieldDefaults(level = AccessLevel.PRIVATE)
public class LeadAssignmentRequest {
    // Phiên bản nhận từ màn hình đọc dữ liệu, không tự tăng ở client.
    @NotNull
    @PositiveOrZero
    private Long expectedVersion;

    @NotNull
    UUID assigneeId;
}
