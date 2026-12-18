package com.crm.korean_pathway_crm.dashboard;

import com.crm.korean_pathway_crm.dashboard.config.LeadDashboardCacheProperties;
import com.crm.korean_pathway_crm.dashboard.dto.LeadDashboardResponse;
import com.crm.korean_pathway_crm.dashboard.service.LeadDashboardCache;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LeadDashboardCacheTest {
    private static final String METRIC = "crm.dashboard.cache.lookup";
    private static final LocalDate DATE = LocalDate.of(2036, 1, 1);
    private static final LeadDashboardResponse RESPONSE = new LeadDashboardResponse(DATE, DATE, 0, 0, 0, List.of());

    @Mock StringRedisTemplate redis;
    @Mock ValueOperations<String, String> values;

    private final LeadDashboardCacheProperties properties = new LeadDashboardCacheProperties();
    private final JsonMapper json = JsonMapper.builder().build();
    private final SimpleMeterRegistry metrics = new SimpleMeterRegistry();

    @Test
    void disabledCacheDoesNotCountLookups() {
        var cache = new LeadDashboardCache(redis, json, properties, metrics);

        assertThat(cache.getOrLoad(DATE, DATE, () -> RESPONSE)).isEqualTo(RESPONSE);

        verifyNoInteractions(redis);
        assertThat(metrics.getMeters()).isEmpty();
    }

    @Test
    void firstRequestMissesAndSecondHitsWithoutQueryingPostgresAgain() {
        var cache = enabledCache();
        var key = properties.getKeyPrefix() + ":result-v2:generation-1:" + DATE + ":" + DATE;
        var cachedJson = json.writeValueAsString(RESPONSE);
        when(values.get(key)).thenReturn(null, cachedJson);

        assertThat(cache.getOrLoad(DATE, DATE, () -> RESPONSE)).isEqualTo(RESPONSE);
        assertThat(cache.getOrLoad(DATE, DATE, () -> {
            throw new AssertionError("A cache hit must not load from PostgreSQL");
        })).isEqualTo(RESPONSE);

        verify(values).set(key, cachedJson, Duration.ofSeconds(properties.getTtlSeconds()));
        assertThat(metrics.get(METRIC).tag("outcome", "miss").counter().count()).isEqualTo(1);
        assertThat(metrics.get(METRIC).tag("outcome", "hit").counter().count()).isEqualTo(1);
        assertThat(metrics.getMeters()).hasSize(2);
    }

    @Test
    void redisReadFailureCountsAsFallback() {
        properties.setEnabled(true);
        var cache = new LeadDashboardCache(redis, json, properties, metrics);
        when(redis.opsForValue()).thenReturn(values);
        when(values.get(properties.getKeyPrefix() + ":generation"))
                .thenThrow(new DataAccessResourceFailureException("Redis unavailable"));

        assertThat(cache.getOrLoad(DATE, DATE, () -> RESPONSE)).isEqualTo(RESPONSE);

        assertThat(metrics.get(METRIC).tag("outcome", "fallback").counter().count()).isEqualTo(1);
        assertThat(metrics.getMeters()).hasSize(1);
    }

    @Test
    void malformedCacheEntryCountsAsFallbackAndIsReplaced() {
        var cache = enabledCache();
        var key = properties.getKeyPrefix() + ":result-v2:generation-1:" + DATE + ":" + DATE;
        when(values.get(key)).thenReturn("{");

        assertThat(cache.getOrLoad(DATE, DATE, () -> RESPONSE)).isEqualTo(RESPONSE);

        verify(values).set(key, json.writeValueAsString(RESPONSE), Duration.ofSeconds(properties.getTtlSeconds()));
        assertThat(metrics.get(METRIC).tag("outcome", "fallback").counter().count()).isEqualTo(1);
        assertThat(metrics.getMeters()).hasSize(1);
    }

    private LeadDashboardCache enabledCache() {
        properties.setEnabled(true);
        when(redis.opsForValue()).thenReturn(values);
        when(values.get(properties.getKeyPrefix() + ":generation")).thenReturn("generation-1");
        return new LeadDashboardCache(redis, json, properties, metrics);
    }
}
