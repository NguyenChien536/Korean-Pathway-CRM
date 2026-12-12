package com.crm.korean_pathway_crm.lead.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table(name = "lead_conversions")
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class LeadConversion {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "lead_id", nullable = false, unique = true)
    private UUID leadId;

    @Column(name = "customer_id", nullable = false)
    private UUID customerId;

    // Nullable để đọc được conversion cũ; API mới luôn lưu hợp đồng đi kèm.
    @Column(name = "contract_id", unique = true)
    private UUID contractId;

    @Column(name = "converted_by")
    private UUID convertedBy;

    @Column(name = "converted_at", nullable = false)
    private LocalDateTime convertedAt;

    @Column(name = "conversion_notes", columnDefinition = "text")
    private String conversionNotes;
}
