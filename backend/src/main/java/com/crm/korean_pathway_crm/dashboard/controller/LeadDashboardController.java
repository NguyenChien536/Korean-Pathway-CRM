package com.crm.korean_pathway_crm.dashboard.controller;

import com.crm.korean_pathway_crm.dashboard.dto.LeadDashboardResponse;
import com.crm.korean_pathway_crm.dashboard.service.LeadDashboardService;
import com.crm.korean_pathway_crm.user.dto.response.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

@RestController
@RequestMapping("/api/v1/dashboard/leads")
@RequiredArgsConstructor
public class LeadDashboardController {
    private final LeadDashboardService service;

    @GetMapping
    public ApiResponse<LeadDashboardResponse> getLeads(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ApiResponse.<LeadDashboardResponse>builder().result(service.getLeadMetrics(from, to)).build();
    }
}
