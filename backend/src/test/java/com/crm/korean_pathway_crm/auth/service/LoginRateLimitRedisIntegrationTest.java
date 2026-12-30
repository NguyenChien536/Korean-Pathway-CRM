package com.crm.korean_pathway_crm.auth.service;

import com.crm.korean_pathway_crm.auth.config.LoginRateLimitProperties;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

// Redis riêng cho test, không dùng dữ liệu thật. Mỗi test chỉ xóa các key UUID của chính nó.
// Đặt REDIS_TEST_HOST (và REDIS_TEST_PORT nếu khác 6379) để chạy các test này.
@EnabledIfEnvironmentVariable(named = "REDIS_TEST_HOST", matches = ".+")
class LoginRateLimitRedisIntegrationTest {
    private LettuceConnectionFactory factory;
    private StringRedisTemplate redis;
    private LoginRateLimitService service;
    private String client;
    private final List<String> createdKeys = new ArrayList<>();

    @BeforeEach
    void setUp() {
        String host = System.getenv("REDIS_TEST_HOST");
        int port = Integer.parseInt(System.getenv().getOrDefault("REDIS_TEST_PORT", "6379"));
        factory = new LettuceConnectionFactory(host, port);
        factory.afterPropertiesSet();
        factory.start();
        redis = new StringRedisTemplate(factory);
        LoginRateLimitProperties properties = new LoginRateLimitProperties();
        properties.setEnabled(true);
        properties.setMaxRequests(3);
        properties.setWindowSeconds(60);
        service = new LoginRateLimitService(redis, properties);
        client = newClient();
    }

    @AfterEach
    void cleanUp() {
        try {
            if (redis != null && !createdKeys.isEmpty()) redis.delete(createdKeys);
        } finally {
            if (factory != null) factory.destroy();
        }
    }

    @Test
    void allowsTheLimitThenReturnsRemainingWait() {
        for (int i = 0; i < 3; i++) assertThat(service.check(client)).isZero();
        assertThat(service.check(client)).isBetween(1L, 60L);
        assertThat(redis.opsForValue().get(key(client))).isEqualTo("4");
    }

    @Test
    void blockedRequestDoesNotExtendTheWindow() {
        for (int i = 0; i < 3; i++) service.check(client);
        redis.expire(key(client), Duration.ofSeconds(5));
        assertThat(service.check(client)).isBetween(1L, 5L);
        assertThat(redis.getExpire(key(client))).isBetween(0L, 5L);
    }

    @Test
    void expirationStartsANewCounter() {
        for (int i = 0; i < 4; i++) service.check(client);
        redis.expire(key(client), Duration.ofMillis(100));
        await().atMost(Duration.ofSeconds(3)).pollInterval(Duration.ofMillis(25))
                .until(() -> !Boolean.TRUE.equals(redis.hasKey(key(client))));
        assertThat(service.check(client)).isZero();
        assertThat(redis.opsForValue().get(key(client))).isEqualTo("1");
        assertThat(redis.getExpire(key(client))).isBetween(1L, 60L);
    }

    @Test
    void repairsAnExistingCounterWithoutExpiration() {
        redis.opsForValue().set(key(client), "1");
        assertThat(redis.getExpire(key(client))).isEqualTo(-1L);
        assertThat(service.check(client)).isZero();
        assertThat(redis.getExpire(key(client))).isBetween(1L, 60L);
    }

    @Test
    void differentClientsHaveIndependentCounters() {
        for (int i = 0; i < 4; i++) service.check(client);
        String other = newClient();
        assertThat(service.check(other)).isZero();
        assertThat(redis.opsForValue().get(key(other))).isEqualTo("1");
        assertThat(service.check(client)).isPositive();
    }

    @Test
    void independentServiceClientsShareTheSameRedisQuota() {
        var secondFactory = new LettuceConnectionFactory(System.getenv("REDIS_TEST_HOST"),
                Integer.parseInt(System.getenv().getOrDefault("REDIS_TEST_PORT", "6379")));
        secondFactory.afterPropertiesSet();
        secondFactory.start();
        try {
            var secondProperties = new LoginRateLimitProperties();
            secondProperties.setEnabled(true);
            secondProperties.setMaxRequests(3);
            secondProperties.setWindowSeconds(60);
            var secondService = new LoginRateLimitService(new StringRedisTemplate(secondFactory), secondProperties);
            assertThat(service.check(client)).isZero();
            assertThat(secondService.check(client)).isZero();
            assertThat(service.check(client)).isZero();
            assertThat(secondService.check(client)).isPositive();
            assertThat(redis.opsForValue().get(key(client))).isEqualTo("4");
        } finally { secondFactory.destroy(); }
    }

    @Test
    @Timeout(20)
    void simultaneousRequestsAllowExactlyThreeWithoutLosingIncrements() throws Exception {
        var executor = Executors.newFixedThreadPool(8);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Long>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < 20; i++) {
                futures.add(executor.submit(() -> {
                    start.await();
                    return service.check(client);
                }));
            }
            start.countDown();
            int allowed = 0;
            for (Future<Long> future : futures) {
                if (future.get(10, TimeUnit.SECONDS) == 0) allowed++;
            }
            assertThat(allowed).isEqualTo(3);
            assertThat(redis.opsForValue().get(key(client))).isEqualTo("20");
            assertThat(redis.getExpire(key(client))).isBetween(1L, 60L);
        } finally { executor.shutdownNow(); }
    }

    private String newClient() {
        String id = "integration-test:" + UUID.randomUUID();
        createdKeys.add(key(id));
        return id;
    }

    private String key(String clientId) { return "crm:rate-limit:login:" + clientId; }
}
