package com.crm.korean_pathway_crm.dashboard.service;

import com.crm.korean_pathway_crm.dashboard.config.LeadDashboardCacheProperties;
import com.crm.korean_pathway_crm.dashboard.dto.LeadDashboardResponse;
import com.crm.korean_pathway_crm.lead.event.LeadDashboardChanged;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.time.LocalDate;
import java.util.UUID;
import java.util.function.Supplier;

@Component
@RequiredArgsConstructor
@Slf4j
public class LeadDashboardCache {
    private final StringRedisTemplate redis;
    private final JsonMapper json;
    private final LeadDashboardCacheProperties properties;
    private final MeterRegistry metrics;

    public LeadDashboardResponse getOrLoad(LocalDate from, LocalDate to, Supplier<LeadDashboardResponse> load) {
        if (!properties.isEnabled()) {
            return load.get();
        }
        String key = null;
        String outcome = "fallback";
        try {
            String generation = getGeneration();
            if (generation != null) {
                // Bỏ qua JSON cache cũ chưa có convertedLeads.
                key = properties.getKeyPrefix() + ":result-v2:" + generation + ":" + from + ":" + to;
                String cached = redis.opsForValue().get(key);
                if (cached != null) {
                    LeadDashboardResponse result = json.readValue(cached, LeadDashboardResponse.class);
                    if (result != null) {
                        recordLookup("hit");
                        return result;
                    }
                } else {
                    outcome = "miss";
                }
            }
        } catch (DataAccessException exception) {
            log.debug("Lead dashboard cache read failed: {}", exception.getClass().getSimpleName());
            key = null;
        } catch (JacksonException exception) {
            log.debug("Lead dashboard cache entry could not be decoded: {}", exception.getClass().getSimpleName());
        }

        recordLookup(outcome);
        LeadDashboardResponse result = load.get();
        if (key != null) {
            try {
                redis.opsForValue().set(key, json.writeValueAsString(result), Duration.ofSeconds(properties.getTtlSeconds()));
            } catch (DataAccessException | JacksonException exception) {
                log.debug("Lead dashboard cache write failed: {}", exception.getClass().getSimpleName());
            }
        }
        return result;
    }

    private void recordLookup(String outcome) {
        metrics.counter("crm.dashboard.cache.lookup", "outcome", outcome).increment();
    }

    @TransactionalEventListener
    public void invalidate(LeadDashboardChanged event) {
        if (!properties.isEnabled()) {
            return;
        }
        try {
            // Đổi phiên bản sau commit. Request cũ đang đọc DB chỉ có thể ghi vào key phiên bản cũ.
            redis.opsForValue().set(generationKey(), UUID.randomUUID().toString());
        } catch (DataAccessException exception) {
            log.debug("Lead dashboard cache invalidation failed: {}", exception.getClass().getSimpleName());
        }
    }

    private String getGeneration() {
        String generation = redis.opsForValue().get(generationKey());
        if (generation != null) {
            return generation;
        }
        // UUID mới giúp key cũ không được dùng lại nếu Redis đã thu hồi key phiên bản.
        String initial = UUID.randomUUID().toString();
        if (Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(generationKey(), initial))) {
            return initial;
        }
        return redis.opsForValue().get(generationKey());
    }

    private String generationKey() {
        return properties.getKeyPrefix() + ":generation";
    }
}
