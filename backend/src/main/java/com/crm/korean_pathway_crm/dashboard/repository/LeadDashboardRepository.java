package com.crm.korean_pathway_crm.dashboard.repository;

import com.crm.korean_pathway_crm.dashboard.dto.LeadDashboardResponse.StageCount;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class LeadDashboardRepository {
    private final JdbcTemplate jdbc;

    public List<StageCount> countByStage(LocalDateTime from, LocalDateTime toExclusive) {
        // Các JOIN đều tới một bản ghi cha. Contact không tham gia nên một Lead luôn chỉ được đếm một lần.
        return jdbc.query("""
                SELECT p.id AS pipeline_id, p.name AS pipeline_name,
                       s.id AS stage_id, s.code AS stage_code, s.name AS stage_name,
                       COUNT(*) AS total_leads,
                       COUNT(*) FILTER (WHERE l.status = 'OPEN') AS open_leads,
                       COUNT(*) FILTER (WHERE l.status = 'CONVERTED') AS converted_leads
                FROM leads l
                JOIN persons person ON person.id = l.person_id AND person.deleted_at IS NULL
                JOIN pipeline_stages s ON s.id = l.stage_id AND s.pipeline_id = l.pipeline_id
                JOIN pipelines p ON p.id = l.pipeline_id
                WHERE l.deleted_at IS NULL AND l.created_at >= ? AND l.created_at < ?
                GROUP BY p.id, p.name, s.id, s.code, s.name, s.order_index
                ORDER BY p.name, p.id, s.order_index
                """, (rs, rowNum) -> new StageCount(
                        rs.getObject("pipeline_id", UUID.class), rs.getString("pipeline_name"),
                        rs.getObject("stage_id", UUID.class), rs.getString("stage_code"), rs.getString("stage_name"),
                        rs.getLong("total_leads"), rs.getLong("open_leads"), rs.getLong("converted_leads")),
                from, toExclusive);
    }
}
