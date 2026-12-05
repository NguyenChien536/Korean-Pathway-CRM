package com.crm.korean_pathway_crm.studentprofile.entity;

import com.crm.korean_pathway_crm.studentprofile.enums.StudentProfileStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

@Entity
@Table(name = "student_profile_status_history")
@Getter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class StudentProfileStatusHistory {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "student_profile_id", nullable = false)
    private UUID studentProfileId;

    @Enumerated(EnumType.STRING)
    @Column(name = "from_status", length = 20)
    private StudentProfileStatus fromStatus;

    @Enumerated(EnumType.STRING)
    @Column(name = "to_status", nullable = false, length = 20)
    private StudentProfileStatus toStatus;

    @Column(name = "changed_by")
    private UUID changedBy;

    @Column(name = "changed_at", nullable = false)
    private LocalDateTime changedAt;

    @Column(length = 1000)
    private String reason;

    @PrePersist
    void onCreate() {
        if (changedAt == null) changedAt = LocalDateTime.now(ZoneOffset.UTC);
    }
}
