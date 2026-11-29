package com.crm.korean_pathway_crm.lead.controller;

import com.crm.korean_pathway_crm.lead.dto.request.LeadConversionRequest;
import com.crm.korean_pathway_crm.lead.dto.response.LeadConversionResponse;
import com.crm.korean_pathway_crm.lead.service.LeadConversionService;
import com.crm.korean_pathway_crm.user.dto.response.ApiResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/leads")
@RequiredArgsConstructor
public class LeadConversionController {
    private final LeadConversionService leadConversionService;

    @PostMapping("/{leadId}/convert")
    public ApiResponse<LeadConversionResponse> convert(@PathVariable UUID leadId,
                                                      @Valid @RequestBody LeadConversionRequest request) {
        return ApiResponse.<LeadConversionResponse>builder()
                .result(leadConversionService.convert(leadId, request)).build();
    }
}
