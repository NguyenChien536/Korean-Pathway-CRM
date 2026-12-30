package com.crm.korean_pathway_crm.auth;

import com.crm.korean_pathway_crm.auth.config.LoginRateLimitProperties;
import com.crm.korean_pathway_crm.auth.dto.AuthenticationRequest;
import com.crm.korean_pathway_crm.auth.filter.LoginRateLimitFilter;
import com.crm.korean_pathway_crm.auth.service.AuthenticationService;
import com.crm.korean_pathway_crm.auth.service.LoginRateLimitService;
import com.crm.korean_pathway_crm.role.entity.Role;
import com.crm.korean_pathway_crm.role.repository.RoleRepository;
import com.crm.korean_pathway_crm.user.entity.User;
import com.crm.korean_pathway_crm.user.repository.UserRepository;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.*;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

// Chạy HTTP thật qua Tomcat + SecurityFilterChain + Redis; key UUID riêng, không FLUSHDB.
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=jdbc:h2:mem:login_rate_http;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "app.rate-limit.login.enabled=true",
        "app.rate-limit.login.max-requests=3",
        "app.rate-limit.login.window-seconds=60"
})
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "REDIS_TEST_HOST", matches = ".+")
class LoginRateLimitHttpIntegrationTest {
    private static final String PREFIX = "crm:integration:login-http:" + UUID.randomUUID() + ":";
    @Autowired Environment environment;
    @Autowired LoginRateLimitProperties properties;
    @Autowired StringRedisTemplate redis;
    @Autowired UserRepository users;
    @Autowired RoleRepository roles;
    @Autowired PasswordEncoder encoder;
    @Autowired MeterRegistry metrics;
    @MockitoSpyBean LoginRateLimitService limiter;
    @MockitoSpyBean AuthenticationService authentication;
    private final JsonMapper json = JsonMapper.builder().build();
    private final HttpClient client = HttpClient.newHttpClient();
    private String baseUrl;
    private User user;

    @DynamicPropertySource
    static void redisProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.data.redis.host", () -> System.getenv("REDIS_TEST_HOST"));
        registry.add("spring.data.redis.port", () -> System.getenv().getOrDefault("REDIS_TEST_PORT", "6379"));
        registry.add("app.rate-limit.login.key-prefix", () -> PREFIX);
    }

    @BeforeEach
    void setUp() {
        properties.setEnabled(true);
        cleanKeys();
        baseUrl = "http://127.0.0.1:" + environment.getRequiredProperty("local.server.port") + "/crm-korean";
        String id = UUID.randomUUID().toString();
        Role role = roles.saveAndFlush(Role.builder().code("RATE_" + id).name("Rate limit test").build());
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        user = users.saveAndFlush(User.builder().username("rate-" + id).email(id + "@test.local")
                .fullName("Rate limit test").passwordHash(encoder.encode("Password1!"))
                .role(role).createdAt(now).updatedAt(now).build());
    }

    @AfterEach
    void cleanUp() { properties.setEnabled(true); cleanKeys(); }

    @Test
    void successfulLoginsAreCountedOnceAndFourthIsBlockedBeforeAuthentication() throws Exception {
        for (int i = 0; i < 3; i++) assertThat(login().statusCode()).isEqualTo(200);
        var blocked = login();
        assertError(blocked, 429, 9010);
        assertThat(Long.parseLong(blocked.headers().firstValue("Retry-After").orElseThrow())).isBetween(1L, 60L);
        assertThat(blocked.headers().firstValue("X-Request-Id")).isPresent();
        assertThat(redis.opsForValue().get(counterKey())).isEqualTo("4");
        verify(authentication, times(3)).authenticate(any(AuthenticationRequest.class));
    }

    @Test
    void wrongCredentialsConsumeQuotaAndBlockedRequestDoesNotIncreaseFailedLoginCount() throws Exception {
        String body = credentials("WrongPassword1!");
        for (int i = 0; i < 3; i++) assertThat(send("POST", "/api/v1/auth/token", body).statusCode()).isEqualTo(401);
        assertError(send("POST", "/api/v1/auth/token", body), 429, 9010);
        assertThat(users.findById(user.getId()).orElseThrow().getFailedLoginCount()).isEqualTo(3);
        verify(authentication, times(3)).authenticate(any(AuthenticationRequest.class));
    }

    @Test
    void malformedBodiesStillConsumeQuotaBeforeControllerValidation() throws Exception {
        for (int i = 0; i < 3; i++) assertThat(send("POST", "/api/v1/auth/token", "{").statusCode()).isEqualTo(400);
        assertError(send("POST", "/api/v1/auth/token", "{"), 429, 9010);
        verify(authentication, never()).authenticate(any(AuthenticationRequest.class));
    }

    @Test
    void changingForwardedHeadersCannotCreateNewClientCounters() throws Exception {
        for (int i = 0; i < 4; i++) {
            var response = send("POST", "/api/v1/auth/token", credentials("Password1!"),
                    "X-Forwarded-For", "203.0.113." + i,
                    "Forwarded", "for=203.0.113." + i,
                    "X-Real-IP", "203.0.113." + i);
            assertThat(response.statusCode()).isEqualTo(i < 3 ? 200 : 429);
        }
        assertThat(redis.opsForValue().get(counterKey())).isEqualTo("4");
    }

    @Test
    void exhaustedLoginQuotaDoesNotBlockRefreshLogoutOrOtherRoutes() throws Exception {
        var first = login();
        String refresh = json.readTree(first.body()).get("result").get("refreshToken").asText();
        login(); login();
        assertError(login(), 429, 9010);
        assertThat(send("POST", "/api/v1/auth/refresh", json.writeValueAsString(Map.of("refreshToken", refresh)))
                .statusCode()).isEqualTo(200);
        assertThat(send("POST", "/api/v1/auth/logout", "{}").statusCode()).isEqualTo(200);
        assertThat(send("GET", "/api/v1/users/me", null).statusCode()).isEqualTo(401);
        assertThat(send("OPTIONS", "/api/v1/auth/token", null).statusCode()).isNotEqualTo(429);
        assertThat(redis.opsForValue().get(counterKey())).isEqualTo("4");
    }

    @Test
    void expiryLetsTheClientLogInAgain() throws Exception {
        for (int i = 0; i < 3; i++) login();
        assertError(login(), 429, 9010);
        String key = counterKey();
        redis.expire(key, Duration.ofMillis(100));
        await().atMost(Duration.ofSeconds(3)).pollInterval(Duration.ofMillis(25))
                .until(() -> !Boolean.TRUE.equals(redis.hasKey(key)));
        assertThat(login().statusCode()).isEqualTo(200);
        assertThat(redis.opsForValue().get(counterKey())).isEqualTo("1");
    }

    @Test
    void disabledLimiterDoesNotCreateCounters() throws Exception {
        properties.setEnabled(false);
        for (int i = 0; i < 5; i++) assertThat(login().statusCode()).isEqualTo(200);
        assertThat(redis.keys(PREFIX + "*")).isEmpty();
    }

    @Test
    void unavailableRedisReturns503WithoutEnteringAuthentication() throws Exception {
        doThrow(new RedisConnectionFailureException("Simulated Redis outage")).when(limiter).check(any());
        double before = count("unavailable");
        var response = login();
        assertError(response, 503, 9011);
        assertThat(response.body()).doesNotContain("Simulated Redis outage", "RedisConnectionFailureException");
        assertThat(count("unavailable")).isEqualTo(before + 1);
        verify(authentication, never()).authenticate(any(AuthenticationRequest.class));
    }

    @Test
    @Timeout(30)
    void concurrentHttpRequestsProduceThreeSuccessesAndSeventeen429s() throws Exception {
        var executor = Executors.newFixedThreadPool(8);
        var start = new CountDownLatch(1);
        List<java.util.concurrent.Future<Integer>> results = new ArrayList<>();
        try {
            for (int i = 0; i < 20; i++) results.add(executor.submit(() -> {
                start.await();
                return login().statusCode();
            }));
            start.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (var result : results) statuses.add(result.get(15, TimeUnit.SECONDS));
            assertThat(statuses.stream().filter(status -> status == 200).count()).isEqualTo(3);
            assertThat(statuses.stream().filter(status -> status == 429).count()).isEqualTo(17);
            assertThat(redis.opsForValue().get(counterKey())).isEqualTo("20");
            verify(authentication, times(3)).authenticate(any(AuthenticationRequest.class));
        } finally { executor.shutdownNow(); }
    }

    private HttpResponse<String> login() throws Exception {
        return send("POST", "/api/v1/auth/token", credentials("Password1!"));
    }

    private String credentials(String password) {
        return json.writeValueAsString(Map.of("username", user.getUsername(), "password", password));
    }

    private HttpResponse<String> send(String method, String path, String body, String... headers) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create(baseUrl + path)).timeout(Duration.ofSeconds(10));
        if (body != null) builder.header("Content-Type", "application/json");
        if (headers.length > 0) builder.headers(headers);
        return client.send(builder.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }

    private void assertError(HttpResponse<String> response, int status, int code) {
        assertThat(response.statusCode()).withFailMessage(response.body()).isEqualTo(status);
        assertThat(json.readTree(response.body()).get("code").asInt()).isEqualTo(code);
        assertThat(response.headers().firstValue("Cache-Control")).hasValue("no-store");
        assertThat(response.headers().firstValue("Pragma")).hasValue("no-cache");
    }

    private String counterKey() {
        Set<String> keys = redis.keys(PREFIX + "*");
        assertThat(keys).hasSize(1);
        return keys.iterator().next();
    }

    private double count(String outcome) {
        var counter = metrics.find(LoginRateLimitFilter.METRIC_NAME).tag("outcome", outcome).counter();
        return counter == null ? 0 : counter.count();
    }

    private void cleanKeys() {
        Set<String> keys = redis.keys(PREFIX + "*");
        if (keys != null && !keys.isEmpty()) redis.delete(keys);
    }
}
