package com.crm.korean_pathway_crm.dashboard.service;

import com.crm.korean_pathway_crm.dashboard.dto.LeadDashboardResponse;
import com.crm.korean_pathway_crm.dashboard.dto.LeadDashboardResponse.StageCount;
import com.crm.korean_pathway_crm.dashboard.repository.LeadDashboardRepository;
import com.crm.korean_pathway_crm.exception.AppException;
import com.crm.korean_pathway_crm.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

@Service
@RequiredArgsConstructor
public class LeadDashboardService {
    private static final int MAX_DAYS = 366;
    private final LeadDashboardRepository repository;

    @Transactional(readOnly = true)
    @PreAuthorize("hasAuthority('REPORTS.READ') and hasAnyRole('SYSTEM_ADMIN', 'MANAGER')")
    public LeadDashboardResponse getLeadMetrics(LocalDate from, LocalDate to) {
        if (from == null || to == null || from.getYear() < 1 || to.getYear() > 9999
                || from.isAfter(to) || ChronoUnit.DAYS.between(from, to) >= MAX_DAYS) {
            throw new AppException(ErrorCode.INVALID_LEAD_DASHBOARD_RANGE);
        }
        // created_at theo UTC. Mốc đầu ngày kế tiếp bao trọn ngày 'to', kể cả phần microsecond.
        var stages = repository.countByStage(from.atStartOfDay(), to.plusDays(1).atStartOfDay());
        // Hai chỉ số tổng lấy từ cùng tập nhóm nên luôn khớp biểu đồ, kể cả lúc Lead đang được cập nhật.
        long total = stages.stream().mapToLong(StageCount::totalLeads).sum();
        long open = stages.stream().mapToLong(StageCount::openLeads).sum();
        return new LeadDashboardResponse(from, to, total, open, stages);
    }
}
