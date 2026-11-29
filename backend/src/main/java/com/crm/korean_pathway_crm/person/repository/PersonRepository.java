package com.crm.korean_pathway_crm.person.repository;

import com.crm.korean_pathway_crm.person.entity.Person;
import org.springframework.data.jpa.repository.JpaRepository;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface PersonRepository extends JpaRepository<Person, UUID> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Person p where p.id = :id and p.deletedAt is null")
    Optional<Person> findActiveForUpdate(@Param("id") UUID id);
}
