package com.crm.korean_pathway_crm.auth.service;

import com.crm.korean_pathway_crm.auth.config.JwtProperties;
import com.crm.korean_pathway_crm.auth.repository.InvalidatedTokenRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

@Service
@RequiredArgsConstructor
@Slf4j
public class AccessTokenRevocationService {
    private final InvalidatedTokenRepository invalidatedTokens;
    private final StringRedisTemplate redis;
    private final JwtProperties properties;

    @Transactional(propagation = Propagation.MANDATORY)
    public void revoke(String jti, Instant expiresAt) {
        if (!expiresAt.isAfter(Instant.now())) {
            return;
        }
        invalidatedTokens.insertIfAbsent(jti, LocalDateTime.ofInstant(expiresAt, ZoneOffset.UTC));
        if (properties.isRevocationCacheEnabled()) {
            // Nếu thu hồi refresh token lỗi và logout rollback, Redis không được giữ JTI này.
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    cacheRevocation(jti, expiresAt);
                }
            });
        }
    }

    public boolean isRevoked(String jti) {
        if (properties.isRevocationCacheEnabled()) {
            try {
                if (Boolean.TRUE.equals(redis.hasKey(key(jti)))) {
                    return true;
                }
            } catch (DataAccessException exception) {
                log.debug("JWT revocation cache lookup failed: {}", exception.getClass().getSimpleName());
            }
        }
        // Chỉ cache kết quả đã thu hồi. Cache miss hoặc lỗi kết nối phải tra DB.
        return invalidatedTokens.existsById(jti);
    }

    private void cacheRevocation(String jti, Instant expiresAt) {
        Duration remaining = Duration.between(Instant.now(), expiresAt);
        if (remaining.toMillis() <= 0) {
            return;
        }
        try {
            // SET có TTL trong cùng một lệnh. Chỉ lưu ID, không lưu JWT hoặc refresh token.
            redis.opsForValue().set(key(jti), "1", remaining);
        } catch (DataAccessException exception) {
            log.debug("JWT revocation cache write failed: {}", exception.getClass().getSimpleName());
        }
    }

    private String key(String jti) {
        return "crm:auth:revoked-jti:" + properties.getIssuer() + ":" + jti;
    }
}
