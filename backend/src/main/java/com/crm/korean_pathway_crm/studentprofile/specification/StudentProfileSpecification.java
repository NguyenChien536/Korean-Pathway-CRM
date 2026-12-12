package com.crm.korean_pathway_crm.studentprofile.specification;

import com.crm.korean_pathway_crm.studentprofile.dto.request.StudentProfileFilterRequest;
import com.crm.korean_pathway_crm.studentprofile.entity.StudentProfile;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.util.StringUtils;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

public final class StudentProfileSpecification {
    private StudentProfileSpecification() {}

    public static Specification<StudentProfile> of(StudentProfileFilterRequest filter, UUID actorId, boolean all) {
        return (root, query, cb) -> {
            List<Predicate> conditions = new ArrayList<>();
            conditions.add(cb.isNull(root.get("deletedAt")));
            // Phạm vi được áp dụng trước khi database đếm và phân trang.
            if (!all) conditions.add(cb.equal(root.get("counselorId"), actorId));
            if (filter.getCustomerId() != null) conditions.add(cb.equal(root.get("customerId"), filter.getCustomerId()));
            if (filter.getCounselorId() != null) conditions.add(cb.equal(root.get("counselorId"), filter.getCounselorId()));
            if (filter.getStageId() != null) conditions.add(cb.equal(root.get("stageId"), filter.getStageId()));
            if (filter.getStatus() != null) conditions.add(cb.equal(root.get("status"), filter.getStatus()));
            if (StringUtils.hasText(filter.getSearch())) {
                String value = filter.getSearch().strip().toLowerCase(Locale.ROOT)
                        .replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
                conditions.add(cb.like(cb.lower(root.get("profileNumber")), "%" + value + "%", '\\'));
            }
            return cb.and(conditions.toArray(Predicate[]::new));
        };
    }
}
