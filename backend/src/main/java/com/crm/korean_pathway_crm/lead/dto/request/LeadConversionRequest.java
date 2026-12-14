package com.crm.korean_pathway_crm.lead.dto.request;

import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

@Getter
@Setter
public class LeadConversionRequest {
    // Phiên bản nhận từ màn hình đọc dữ liệu, không tự tăng ở client.
    @NotNull
    @PositiveOrZero
    private Long expectedVersion;

    @NotBlank
    @Size(max = 80)
    private String contractNumber;

    // Theo quy ước thời gian UTC của dự án; service kiểm tra không nằm trong tương lai.
    @NotNull
    private LocalDateTime contractSignedAt;

    @Size(max = 1000)
    private String notes;
}
