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
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

@Entity
@Table(name = "student_profiles")
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class StudentProfile {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    // Hibernate tăng version khi cập nhật. Request cũ không được tác động lên vòng xử lý mới.
    // Để null trước persist để Spring Data nhận đúng đây là entity mới; Hibernate khởi tạo bằng 0.
    @Version
    @Column(nullable = false)
    private Long version;

    @Column(name = "customer_id", nullable = false, updatable = false)
    private UUID customerId;

    @Column(name = "profile_number", nullable = false, unique = true, length = 50, updatable = false)
    private String profileNumber;

    @Column(name = "pipeline_id", nullable = false)
    private UUID pipelineId;

    @Column(name = "stage_id", nullable = false)
    private UUID stageId;

    @Column(name = "counselor_id")
    private UUID counselorId;

    @Column(name = "target_degree", length = 100)
    private String targetDegree;

    @Column(name = "target_major", length = 150)
    private String targetMajor;

    @Column(name = "target_intake", length = 50)
    private String targetIntake;

    @Column(name = "visa_type_code", length = 30)
    private String visaTypeCode;

    @Column(name = "service_fee", precision = 14, scale = 2)
    private BigDecimal serviceFee;

    @Column(name = "tuition_estimate", precision = 14, scale = 2)
    private BigDecimal tuitionEstimate;

    @Column(name = "translation_fee", precision = 14, scale = 2)
    private BigDecimal translationFee;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Builder.Default
    @Column(name = "currency_code", nullable = false, length = 3, columnDefinition = "char(3)")
    private String currencyCode = "VND";

    @Enumerated(EnumType.STRING)
    @Builder.Default
    @Column(nullable = false, length = 20)
    private StudentProfileStatus status = StudentProfileStatus.OPEN;

    @Column(name = "opened_at", nullable = false)
    private LocalDateTime openedAt;

    @Column(name = "closed_at")
    private LocalDateTime closedAt;

    @Column(name = "deleted_at")
    private LocalDateTime deletedAt;

    @Column(name = "created_by")
    private UUID createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_by")
    private UUID updatedBy;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @PrePersist
    void onCreate() {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        if (openedAt == null) openedAt = now;
        if (createdAt == null) createdAt = now;
        if (updatedAt == null) updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = LocalDateTime.now(ZoneOffset.UTC);
    }
}
