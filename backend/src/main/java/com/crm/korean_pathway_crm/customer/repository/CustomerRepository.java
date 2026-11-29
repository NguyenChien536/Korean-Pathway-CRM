package com.crm.korean_pathway_crm.customer.repository;

import com.crm.korean_pathway_crm.customer.entity.Customer;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface CustomerRepository extends JpaRepository<Customer, UUID> {
    boolean existsByPersonId(UUID personId);
}
