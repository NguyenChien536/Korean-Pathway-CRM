package com.crm.korean_pathway_crm.auth;

import com.crm.korean_pathway_crm.auth.repository.InvalidatedTokenRepository;
import com.crm.korean_pathway_crm.auth.service.AccessTokenRevocationService;
import com.crm.korean_pathway_crm.role.entity.Role;
import com.crm.korean_pathway_crm.role.repository.RoleRepository;
import com.crm.korean_pathway_crm.user.entity.User;
import com.crm.korean_pathway_crm.user.repository.UserRepository;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=${MIGRATION_TEST_DB_URL}",
        "spring.datasource.username=${MIGRATION_TEST_DB_USERNAME}",
        "spring.datasource.password=${MIGRATION_TEST_DB_PASSWORD}",
        "spring.datasource.driver-class-name=org.postgresql.Driver",
        "spring.flyway.enabled=true",
        "spring.jpa.hibernate.ddl-auto=validate",
        "jwt.revocation-cache-enabled=true"
})
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "REDIS_TEST_HOST", matches = ".+")
@EnabledIfEnvironmentVariable(named = "MIGRATION_TEST_DB_URL", matches = ".+")
class AccessTokenRevocationIntegrationTest {
    private static final String ISSUER = "jti-integration-" + UUID.randomUUID();
    private static final String PASSWORD = "Password1!";
    private final HttpClient client = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();
    @Autowired Environment environment;
    @Autowired UserRepository users;
    @Autowired RoleRepository roles;
    @Autowired PasswordEncoder passwordEncoder;
    @Autowired AccessTokenRevocationService revocations;
    @Autowired PlatformTransactionManager transactionManager;
    @MockitoSpyBean InvalidatedTokenRepository invalidatedTokens;
    @MockitoSpyBean StringRedisTemplate redis;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("jwt.issuer", () -> ISSUER);
        registry.add("spring.data.redis.host", () -> System.getenv("REDIS_TEST_HOST"));
        registry.add("spring.data.redis.port", () -> System.getenv().getOrDefault("REDIS_TEST_PORT", "6379"));
    }

    @Test
    void logoutCachesRevocationAndBothProtectedRequestsAndIntrospectionRejectIt() throws Exception {
        var session = signIn();
        var other = signIn();
        String key = key(session.jti());

        assertThat(send("GET", "/users/me", session.access(), null).statusCode()).isEqualTo(200);
        assertThat(send("POST", "/auth/logout", session.access(), Map.of("refreshToken", session.refresh())).statusCode())
                .isEqualTo(200);

        assertThat(redis.opsForValue().get(key)).isEqualTo("1");
        long expectedSeconds = Duration.between(Instant.now(), session.expiry()).toSeconds();
        assertThat(redis.getExpire(key)).isBetween(expectedSeconds - 2, expectedSeconds + 1);
        assertThat(send("GET", "/users/me", session.access(), null).statusCode()).isEqualTo(401);
        var introspected = send("POST", "/auth/introspect", other.access(), Map.of("token", session.access()));
        assertThat(introspected.statusCode()).isEqualTo(200);
        assertThat(json.readTree(introspected.body()).path("result").path("valid").asBoolean()).isFalse();
        // Gọi GET trước logout đã tra DB một lần. Các lượt kiểm tra JTI sau logout trúng cache.
        verify(invalidatedTokens).existsById(session.jti());

        assertThat(redis.delete(key)).isTrue();
        assertThat(send("GET", "/users/me", session.access(), null).statusCode()).isEqualTo(401);
        assertThat(send("POST", "/auth/refresh", null, Map.of("refreshToken", session.refresh())).statusCode()).isEqualTo(401);
        assertThat(send("GET", "/users/me", other.access(), null).statusCode()).isEqualTo(200);
    }

    @Test
    void redisErrorsStillUseDurableRevocation() throws Exception {
        var session = signIn();
        doThrow(new RedisConnectionFailureException("test outage")).when(redis).opsForValue();
        doThrow(new RedisConnectionFailureException("test outage")).when(redis).hasKey(key(session.jti()));

        assertThat(send("POST", "/auth/logout", session.access(), null).statusCode()).isEqualTo(200);
        assertThat(invalidatedTokens.existsById(session.jti())).isTrue();
        assertThat(send("GET", "/users/me", session.access(), null).statusCode()).isEqualTo(401);
    }

    @Test
    void rollbackDoesNotPublishRevocationAndExpiredJwtIsNotStored() {
        String rolledBack = UUID.randomUUID().toString();
        String expired = UUID.randomUUID().toString();
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            revocations.revoke(rolledBack, Instant.now().plusSeconds(60));
            status.setRollbackOnly();
        });
        new TransactionTemplate(transactionManager).executeWithoutResult(status ->
                revocations.revoke(expired, Instant.now().minusSeconds(1)));

        assertThat(redis.hasKey(key(rolledBack))).isFalse();
        assertThat(redis.hasKey(key(expired))).isFalse();
        assertThat(invalidatedTokens.existsById(rolledBack)).isFalse();
        assertThat(invalidatedTokens.existsById(expired)).isFalse();
    }

    @Test
    void cacheKeyActuallyExpires() {
        String id = UUID.randomUUID().toString();
        new TransactionTemplate(transactionManager).executeWithoutResult(status ->
                revocations.revoke(id, Instant.now().plusSeconds(3)));

        assertThat(redis.hasKey(key(id))).isTrue();
        await().atMost(Duration.ofSeconds(6)).until(() -> Boolean.FALSE.equals(redis.hasKey(key(id))));
    }

    @Test
    @Timeout(20)
    void concurrentLogoutOfSameJwtSucceedsTwice() throws Exception {
        var session = signIn();
        var request = request("POST", "/auth/logout", session.access(), null);
        var first = client.sendAsync(request, HttpResponse.BodyHandlers.ofString());
        var second = client.sendAsync(request, HttpResponse.BodyHandlers.ofString());

        assertThat(first.get(10, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
        assertThat(second.get(10, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
        assertThat(redis.hasKey(key(session.jti()))).isTrue();
        assertThat(send("GET", "/users/me", session.access(), null).statusCode()).isEqualTo(401);
        redis.delete(key(session.jti()));
    }

    private Session signIn() throws Exception {
        String id = UUID.randomUUID().toString();
        Role role = roles.findByCodeIgnoreCase("COUNSELOR").orElseThrow();
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        var user = users.saveAndFlush(User.builder().username("jti-" + id).email(id + "@test.local")
                .fullName("JTI test").passwordHash(passwordEncoder.encode(PASSWORD)).role(role)
                .createdAt(now).updatedAt(now).build());
        var response = send("POST", "/auth/token", null, Map.of("username", user.getUsername(), "password", PASSWORD));
        assertThat(response.statusCode()).withFailMessage("Test login failed with HTTP %s", response.statusCode()).isEqualTo(200);
        var result = json.readTree(response.body()).path("result");
        String access = result.path("accessToken").asText();
        var claims = SignedJWT.parse(access).getJWTClaimsSet();
        return new Session(access, result.path("refreshToken").asText(), claims.getJWTID(),
                claims.getExpirationTime().toInstant());
    }

    private HttpResponse<String> send(String method, String path, String access, Map<String, String> body) throws Exception {
        return client.send(request(method, path, access, body), HttpResponse.BodyHandlers.ofString());
    }

    private HttpRequest request(String method, String path, String access, Map<String, String> body) {
        var builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:"
                + environment.getRequiredProperty("local.server.port") + "/crm-korean/api/v1" + path))
                .timeout(Duration.ofSeconds(8));
        if (access != null) {
            builder.header("Authorization", "Bearer " + access);
        }
        if (body == null) {
            return builder.method(method, HttpRequest.BodyPublishers.noBody()).build();
        }
        return builder.header("Content-Type", "application/json")
                .method(method, HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build();
    }

    private String key(String jti) {
        return "crm:auth:revoked-jti:" + ISSUER + ":" + jti;
    }

    private record Session(String access, String refresh, String jti, Instant expiry) {}
}
