package com.crm.korean_pathway_crm.dashboard.service;

import com.crm.korean_pathway_crm.dashboard.dto.LeadDashboardResponse;
import com.crm.korean_pathway_crm.dashboard.dto.LeadDashboardResponse.StageCount;
import com.crm.korean_pathway_crm.dashboard.repository.LeadDashboardRepository;
import com.crm.korean_pathway_crm.lead.dto.request.LeadCreationDateRange;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;

@Service
@RequiredArgsConstructor
public class LeadDashboardService {
    private final LeadDashboardRepository repository;
    private final LeadDashboardCache cache;

    @Transactional(readOnly = true)
    @PreAuthorize("hasAuthority('REPORTS.READ') and hasAnyRole('SYSTEM_ADMIN', 'MANAGER')")
    public LeadDashboardResponse getLeadMetrics(LocalDate from, LocalDate to) {
        var range = LeadCreationDateRange.of(from, to);
        return cache.getOrLoad(from, to, () -> loadMetrics(from, to, range));
    }

    private LeadDashboardResponse loadMetrics(LocalDate from, LocalDate to, LeadCreationDateRange range) {
        var stages = repository.countByStage(range.fromInclusive(), range.toExclusive());
        // Thẻ tổng và biểu đồ dùng chung kết quả truy vấn, kể cả lúc Lead đang được cập nhật.
        long total = stages.stream().mapToLong(StageCount::totalLeads).sum();
        long open = stages.stream().mapToLong(StageCount::openLeads).sum();
        long converted = stages.stream().mapToLong(StageCount::convertedLeads).sum();
        return new LeadDashboardResponse(from, to, total, open, converted, stages);
    }
}
