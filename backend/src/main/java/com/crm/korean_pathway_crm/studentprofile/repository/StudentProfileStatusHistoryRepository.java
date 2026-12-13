package com.crm.korean_pathway_crm.studentprofile.repository;

import com.crm.korean_pathway_crm.studentprofile.entity.StudentProfileStatusHistory;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface StudentProfileStatusHistoryRepository extends JpaRepository<StudentProfileStatusHistory, UUID> {
}
