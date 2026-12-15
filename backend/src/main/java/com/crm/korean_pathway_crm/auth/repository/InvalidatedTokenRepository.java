package com.crm.korean_pathway_crm.auth.repository;

import com.crm.korean_pathway_crm.auth.entity.InvalidatedToken;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;

@Repository
public interface InvalidatedTokenRepository extends JpaRepository<InvalidatedToken, String> {
    // Gửi logout nhiều lần hoặc đồng thời vẫn chỉ tạo một bản ghi cho JWT này.
    @Modifying
    @Query(value = "INSERT INTO invalidated_token (id, expiry_time) VALUES (:jti, :expiryTime) ON CONFLICT DO NOTHING",
            nativeQuery = true)
    void insertIfAbsent(@Param("jti") String jti, @Param("expiryTime") LocalDateTime expiryTime);

    @Modifying
    @Query("DELETE FROM InvalidatedToken token WHERE token.expiryTime <= :now")
    int deleteExpiredTokens(@Param("now") LocalDateTime now);
}
