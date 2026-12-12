package com.crm.korean_pathway_crm.contract.repository;

import com.crm.korean_pathway_crm.contract.entity.Contract;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface ContractRepository extends JpaRepository<Contract, UUID> {
    boolean existsByContractNumber(String contractNumber);
}
