package com.crm.korean_pathway_crm.integration.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record MockLeadWebhookRequest(
        @NotBlank @Size(max = 100) String accountId,
        @NotBlank @Size(max = 150) String externalKey,
        @NotBlank @Size(min = 2, max = 200) String fullName,
        @NotBlank @Size(max = 32) String phone
) {
}
