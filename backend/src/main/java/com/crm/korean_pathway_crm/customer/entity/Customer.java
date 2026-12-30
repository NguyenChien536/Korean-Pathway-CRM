package com.crm.korean_pathway_crm.customer.entity;

import com.crm.korean_pathway_crm.customer.enums.CustomerStatus;
import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

@Entity
@Table(name = "customers")
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class Customer {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    // Version do Hibernate quản lý; để null trước khi tạo entity mới.
    @Version
    @Column(nullable = false)
    private Long version;

    // Giữ nguyên danh tính Person khi chuyển từ Lead sang khách hàng chính thức.
    @Column(name = "person_id", nullable = false, unique = true, updatable = false)
    private UUID personId;

    @Column(name = "customer_number", nullable = false, unique = true, length = 50, updatable = false)
    private String customerNumber;

    // Counselor tiếp tục chăm sóc sau khi convert, độc lập với người tạo bản ghi.
    @Column(name = "assigned_to")
    private UUID assignedTo;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    @Builder.Default
    private CustomerStatus status = CustomerStatus.ACTIVE;

    @Column(name = "became_customer_at", nullable = false)
    private LocalDateTime becameCustomerAt;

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
        if (becameCustomerAt == null) {
            becameCustomerAt = now;
        }
        createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = LocalDateTime.now(ZoneOffset.UTC);
    }
}
