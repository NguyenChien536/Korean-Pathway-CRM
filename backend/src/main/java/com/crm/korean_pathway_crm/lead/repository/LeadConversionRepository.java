package com.crm.korean_pathway_crm.lead.repository;

import com.crm.korean_pathway_crm.lead.entity.LeadConversion;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface LeadConversionRepository extends JpaRepository<LeadConversion, UUID> {
    Optional<LeadConversion> findByLeadId(UUID leadId);
}
