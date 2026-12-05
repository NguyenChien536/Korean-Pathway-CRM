package com.crm.korean_pathway_crm.studentprofile.repository;

import com.crm.korean_pathway_crm.studentprofile.entity.StudentProfile;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface StudentProfileRepository extends JpaRepository<StudentProfile, UUID> {
}
