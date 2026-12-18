package com.crm.korean_pathway_crm.dashboard.dto;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record LeadDashboardResponse(LocalDate from, LocalDate to, long totalLeads, long openLeads,
                                    long convertedLeads,
                                    List<StageCount> stages) {
    public record StageCount(UUID pipelineId, String pipelineName, UUID stageId, String stageCode,
                             String stageName, long totalLeads, long openLeads, long convertedLeads) {}
}
