package com.crm.korean_pathway_crm.auth.service;

import com.crm.korean_pathway_crm.auth.config.LoginRateLimitProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

import java.util.List;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class LoginRateLimitServiceTest {
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final LoginRateLimitProperties properties = new LoginRateLimitProperties();
    private final LoginRateLimitService service = new LoginRateLimitService(redis, properties);

    @BeforeEach
    void enableLimiter() { properties.setEnabled(true); }

    @Test
    void disabledLimiterDoesNotContactRedis() {
        properties.setEnabled(false);
        assertThat(service.check("127.0.0.1")).isZero();
        verifyNoInteractions(redis);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    void invalidClientDoesNotCreateASharedCounter(String client) {
        assertThatIllegalArgumentException().isThrownBy(() -> service.check(client));
        verifyNoInteractions(redis);
    }

    @ParameterizedTest
    @ValueSource(longs = {0, 17})
    void forwardsConfiguredWindowAndLimitAndReturnsTheDecision(long wait) {
        when(redis.execute(org.mockito.ArgumentMatchers.<RedisScript<Long>>any(),
                eq(List.of("crm:rate-limit:login:127.0.0.1")), eq("60"), eq("10")))
                .thenReturn(wait);
        assertThat(service.check("127.0.0.1")).isEqualTo(wait);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(longs = {-1})
    void missingOrInvalidDecisionIsNotTreatedAsAllowed(Long wait) {
        when(redis.execute(org.mockito.ArgumentMatchers.<RedisScript<Long>>any(), anyList(), any(), any()))
                .thenReturn(wait);
        assertThatIllegalStateException().isThrownBy(() -> service.check("127.0.0.1"));
    }

    @Test
    void redisFailureIsPropagatedInsteadOfAllowingTheRequest() {
        when(redis.execute(org.mockito.ArgumentMatchers.<RedisScript<Long>>any(), anyList(), any(), any()))
                .thenThrow(new RedisConnectionFailureException("Simulated connection failure"));
        assertThatThrownBy(() -> service.check("127.0.0.1"))
                .isInstanceOf(RedisConnectionFailureException.class);
    }
}
