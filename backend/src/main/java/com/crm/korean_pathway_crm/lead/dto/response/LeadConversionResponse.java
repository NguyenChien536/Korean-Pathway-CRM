package com.crm.korean_pathway_crm.lead.dto.response;

import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;
import java.util.UUID;

@Getter
@Setter
public class LeadConversionResponse {
    private UUID conversionId;
    private UUID leadId;
    private UUID personId;
    private UUID customerId;
    private String customerNumber;
    private UUID contractId;
    private String contractNumber;
    private LocalDateTime contractSignedAt;
    private UUID convertedBy;
    private LocalDateTime convertedAt;
}
