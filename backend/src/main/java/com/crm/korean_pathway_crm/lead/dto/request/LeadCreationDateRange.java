package com.crm.korean_pathway_crm.lead.dto.request;

import com.crm.korean_pathway_crm.exception.AppException;
import com.crm.korean_pathway_crm.exception.ErrorCode;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;

public record LeadCreationDateRange(LocalDateTime fromInclusive, LocalDateTime toExclusive) {
    public static LeadCreationDateRange of(LocalDate from, LocalDate to) {
        if (from == null || to == null || from.getYear() < 1 || to.getYear() > 9999
                || from.isAfter(to) || ChronoUnit.DAYS.between(from, to) >= 366) {
            throw new AppException(ErrorCode.INVALID_LEAD_DASHBOARD_RANGE);
        }
        // created_at dùng UTC. Mốc loại trừ là đầu ngày sau ngày cuối của bộ lọc.
        return new LeadCreationDateRange(from.atStartOfDay(), to.plusDays(1).atStartOfDay());
    }
}
