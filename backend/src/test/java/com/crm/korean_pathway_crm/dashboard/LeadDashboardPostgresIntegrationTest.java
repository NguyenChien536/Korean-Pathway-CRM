package com.crm.korean_pathway_crm.dashboard;

import com.crm.korean_pathway_crm.dashboard.config.LeadDashboardCacheProperties;
import com.crm.korean_pathway_crm.dashboard.repository.LeadDashboardRepository;
import com.crm.korean_pathway_crm.lead.event.LeadDashboardChanged;
import com.crm.korean_pathway_crm.role.repository.RoleRepository;
import com.crm.korean_pathway_crm.user.entity.User;
import com.crm.korean_pathway_crm.user.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.env.Environment;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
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
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=${MIGRATION_TEST_DB_URL}",
        "spring.datasource.username=${MIGRATION_TEST_DB_USERNAME}",
        "spring.datasource.password=${MIGRATION_TEST_DB_PASSWORD}",
        "spring.datasource.driver-class-name=org.postgresql.Driver",
        "spring.flyway.enabled=true",
        "spring.jpa.hibernate.ddl-auto=validate"
})
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "MIGRATION_TEST_DB_URL", matches = ".+")
class LeadDashboardPostgresIntegrationTest {
    private static final String TEST_PASSWORD = "Password1!";
    private static final String CACHE_PREFIX = "crm:test:dashboard:" + UUID.randomUUID();
    @Autowired Environment environment;
    @Autowired JdbcTemplate jdbc;
    @Autowired RoleRepository roles;
    @Autowired UserRepository users;
    @Autowired PasswordEncoder encoder;
    @Autowired LeadDashboardCacheProperties cacheProperties;
    @Autowired ApplicationEventPublisher events;
    @Autowired PlatformTransactionManager transactionManager;
    @MockitoSpyBean StringRedisTemplate redis;
    @MockitoSpyBean LeadDashboardRepository metrics;

    private final HttpClient http = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();
    private String baseUrl;

    @DynamicPropertySource
    static void redisConfig(DynamicPropertyRegistry registry) {
        registry.add("spring.data.redis.host", () -> System.getenv().getOrDefault("REDIS_TEST_HOST", "localhost"));
        registry.add("spring.data.redis.port", () -> System.getenv().getOrDefault("REDIS_TEST_PORT", "6379"));
        registry.add("app.dashboard.cache.key-prefix", () -> CACHE_PREFIX);
    }

    @BeforeEach
    void configureUrl() {
        cacheProperties.setEnabled(false);
        baseUrl = "http://127.0.0.1:" + environment.getRequiredProperty("local.server.port") + "/crm-korean/api/v1";
    }

    @Test
    void countsOnlyVisibleLeadsWithinInclusiveUtcDatesAndUsesCurrentStatus() throws Exception {
        lead("2035-04-01 00:00:00", "NEW", "OPEN", false, false);
        lead("2035-04-02 23:59:59.999999", "CONTACTED", "OPEN", false, false);
        lead("2035-04-02 23:30:00", "WON", "CONVERTED", false, false);
        lead("2035-03-31 23:59:59.999999", "WON", "CONVERTED", false, false);
        lead("2035-04-03 00:00:00", "NEW", "OPEN", false, false);
        lead("2035-04-02 12:00:00", "NEW", "OPEN", true, false);
        lead("2035-04-02 12:00:00", "NEW", "OPEN", false, true);

        var response = dashboard("?from=2035-04-01&to=2035-04-02", login("MANAGER"));
        assertThat(response.statusCode()).isEqualTo(200);
        var result = json.readTree(response.body()).path("result");
        assertThat(result.path("totalLeads").asLong()).isEqualTo(3L);
        assertThat(result.path("openLeads").asLong()).isEqualTo(2L);
        assertThat(result.path("convertedLeads").asLong(-1)).isEqualTo(1L);
        var stages = result.path("stages");
        assertThat(stages.size()).isEqualTo(3);
        assertThat(stages.get(0).path("stageCode").asText()).isEqualTo("NEW");
        assertThat(stages.get(0).path("convertedLeads").asLong(-1)).isZero();
        assertThat(stages.get(1).path("stageCode").asText()).isEqualTo("CONTACTED");
        assertThat(stages.get(2).path("stageCode").asText()).isEqualTo("WON");
        assertThat(stages.get(2).path("totalLeads").asLong()).isEqualTo(1L);
        assertThat(stages.get(2).path("openLeads").asLong()).isZero();
        assertThat(stages.get(2).path("convertedLeads").asLong(-1)).isEqualTo(1L);
    }

    @Test
    void returnsZeroAndEmptyStageListWhenNoLeadMatches() throws Exception {
        var response = dashboard("?from=2035-05-01&to=2035-05-01", login("SYSTEM_ADMIN"));
        assertThat(response.statusCode()).isEqualTo(200);
        var result = json.readTree(response.body()).path("result");
        assertThat(result.path("totalLeads").asLong(-1)).isZero();
        assertThat(result.path("openLeads").asLong(-1)).isZero();
        assertThat(result.path("convertedLeads").asLong(-1)).isZero();
        assertThat(result.path("stages").isArray()).isTrue();
        assertThat(result.path("stages").size()).isZero();
    }

    @Test
    void rejectsMalformedReversedAndOversizedRanges() throws Exception {
        String token = login("MANAGER");
        assertThat(dashboard("?to=2035-04-03", token).statusCode()).isEqualTo(400);
        assertThat(dashboard("?from=2035-04-32&to=2035-05-01", token).statusCode()).isEqualTo(400);
        for (String query : new String[]{
                "?from=2035-04-03&to=2035-04-01", "?from=2035-04-01&to=2036-04-02"}) {
            var response = dashboard(query, token);
            assertThat(response.statusCode()).isEqualTo(400);
            assertThat(json.readTree(response.body()).path("code").asInt()).isEqualTo(9012);
        }
    }

    @Test
    void rejectsAnonymousAndCounselorRequests() throws Exception {
        String query = "?from=2035-04-01&to=2035-04-02";
        assertThat(dashboard(query, null).statusCode()).isEqualTo(401);
        assertThat(dashboard(query, login("COUNSELOR")).statusCode()).isEqualTo(403);
    }

    @Test
    void drillDownPaginatesWithinTheDatesAndStageFromDashboard() throws Exception {
        UUID first = lead("2035-06-01 00:00:00", "NEW", "OPEN", false, false);
        UUID second = lead("2035-06-02 23:59:59.999999", "NEW", "OPEN", false, false);
        lead("2035-06-03 00:00:00", "NEW", "OPEN", false, false);
        lead("2035-06-02 12:00:00", "CONTACTED", "OPEN", false, false);
        lead("2035-06-02 12:00:00", "NEW", "OPEN", true, false);
        lead("2035-06-02 12:00:00", "NEW", "OPEN", false, true);

        String token = login("MANAGER");
        String filter = "/leads?createdFrom=2035-06-01&createdTo=2035-06-02&size=1&stageId=" + stageId("NEW");
        var firstPage = result(get(filter + "&page=0", token));
        var secondPage = result(get(filter + "&page=1", token));
        assertThat(firstPage.path("content").get(0).path("id").asText()).isEqualTo(second.toString());
        assertThat(secondPage.path("content").get(0).path("id").asText()).isEqualTo(first.toString());
        assertThat(firstPage.path("totalElements").asInt()).isEqualTo(2);
        assertThat(secondPage.path("totalPages").asInt()).isEqualTo(2);
        assertThat(get("/leads?createdFrom=2035-06-01", token).statusCode()).isEqualTo(400);
        var counselorPage = result(get(filter, login("COUNSELOR")));
        assertThat(counselorPage.path("totalElements").asLong(-1)).isZero();
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "REDIS_TEST_HOST", matches = ".+")
    void cacheHitSkipsAggregateAndDifferentDatesHaveSeparateKeys() throws Exception {
        cacheProperties.setEnabled(true);
        lead("2035-07-01 12:00:00", "WON", "CONVERTED", false, false);
        var from = LocalDate.of(2035, 7, 1);
        var toExclusive = from.plusDays(1).atStartOfDay();
        String token = login("MANAGER");

        var first = result(dashboard("?from=2035-07-01&to=2035-07-01", token));
        var cached = result(dashboard("?from=2035-07-01&to=2035-07-01", token));
        assertThat(first.path("totalLeads").asInt()).isEqualTo(1);
        assertThat(first.path("convertedLeads").asInt(-1)).isEqualTo(1);
        assertThat(cached).isEqualTo(first);
        verify(metrics, times(1)).countByStage(from.atStartOfDay(), toExclusive);
        String key = CACHE_PREFIX + ":result-v2:" + redis.opsForValue().get(CACHE_PREFIX + ":generation")
                + ":" + from + ":" + from;
        assertThat(redis.getExpire(key)).isBetween(1L, cacheProperties.getTtlSeconds());
        var empty = result(dashboard("?from=2035-07-02&to=2035-07-02", token));
        assertThat(empty.path("totalLeads").asLong(-1)).isZero();
        assertThat(dashboard("?from=2035-07-01&to=2035-07-01", login("COUNSELOR")).statusCode()).isEqualTo(403);
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "REDIS_TEST_HOST", matches = ".+")
    void rolledBackChangeKeepsCacheAndCommittedStageMoveRefreshesIt() throws Exception {
        cacheProperties.setEnabled(true);
        UUID id = lead("2035-08-01 12:00:00", "NEW", "OPEN", false, false);
        String token = login("MANAGER");
        String query = "?from=2035-08-01&to=2035-08-01";
        assertThat(result(dashboard(query, token)).path("stages").get(0).path("stageCode").asText()).isEqualTo("NEW");
        String generationKey = CACHE_PREFIX + ":generation";
        String generation = redis.opsForValue().get(generationKey);

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            events.publishEvent(new LeadDashboardChanged());
            status.setRollbackOnly();
        });
        assertThat(redis.opsForValue().get(generationKey)).isEqualTo(generation);

        var request = HttpRequest.newBuilder(URI.create(baseUrl + "/leads/" + id + "/stage"))
                .header("Authorization", "Bearer " + token).header("Content-Type", "application/json")
                .timeout(Duration.ofSeconds(10))
                .method("PATCH", HttpRequest.BodyPublishers.ofString(json.writeValueAsString(
                        Map.of("stageId", stageId("CONTACTED"), "expectedVersion", 0)))).build();
        var response = http.send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).withFailMessage(response.body()).isEqualTo(200);
        assertThat(redis.opsForValue().get(generationKey)).isNotEqualTo(generation);
        var refreshed = result(dashboard(query, token));
        assertThat(refreshed.path("stages").get(0).path("stageCode").asText()).isEqualTo("CONTACTED");
        assertThat(refreshed.path("totalLeads").asInt()).isEqualTo(1);
    }

    @Test
    void unavailableRedisFallsBackToPostgres() throws Exception {
        cacheProperties.setEnabled(true);
        lead("2035-09-01 12:00:00", "NEW", "OPEN", false, false);
        doThrow(new RedisConnectionFailureException("test connection failure")).when(redis).opsForValue();
        var body = result(dashboard("?from=2035-09-01&to=2035-09-01", login("MANAGER")));
        assertThat(body.path("totalLeads").asInt()).isEqualTo(1);
        verify(metrics).countByStage(any(), any());
    }

    private UUID lead(String createdAt, String stage, String status, boolean leadDeleted, boolean personDeleted) {
        LocalDateTime created = LocalDateTime.parse(createdAt.replace(' ', 'T'));
        LocalDateTime deleted = created.plusHours(1);
        UUID person = jdbc.queryForObject("""
                INSERT INTO persons (full_name, deleted_at) VALUES ('Synthetic Lead', ?) RETURNING id
                """, UUID.class, personDeleted ? deleted : null);
        return jdbc.queryForObject("""
                INSERT INTO leads (person_id, pipeline_id, stage_id, status, created_at, deleted_at, converted_at)
                SELECT ?, p.id, s.id, ?, ?, ?, ?
                FROM pipelines p JOIN pipeline_stages s ON s.pipeline_id = p.id
                WHERE p.code = 'LEAD_DEFAULT' AND s.code = ?
                RETURNING leads.id
                """, UUID.class, person, status, created, leadDeleted ? deleted : null,
                status.equals("CONVERTED") ? created.plusHours(1) : null, stage);
    }

    private UUID stageId(String code) {
        return jdbc.queryForObject("""
                SELECT s.id FROM pipeline_stages s JOIN pipelines p ON p.id = s.pipeline_id
                WHERE p.code = 'LEAD_DEFAULT' AND s.code = ?
                """, UUID.class, code);
    }

    private String login(String roleCode) throws Exception {
        String id = UUID.randomUUID().toString();
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        User user = users.saveAndFlush(User.builder().username("dash-" + id).email(id + "@test.local")
                .fullName("Dashboard test").passwordHash(encoder.encode(TEST_PASSWORD))
                .role(roles.findByCodeIgnoreCase(roleCode).orElseThrow())
                .createdAt(now).updatedAt(now).build());
        var request = HttpRequest.newBuilder(URI.create(baseUrl + "/auth/token"))
                .timeout(Duration.ofSeconds(8)).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(
                        Map.of("username", user.getUsername(), "password", TEST_PASSWORD)))).build();
        var response = http.send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        return json.readTree(response.body()).path("result").path("accessToken").asText();
    }

    private HttpResponse<String> dashboard(String query, String token) throws Exception {
        return get("/dashboard/leads" + query, token);
    }

    private HttpResponse<String> get(String path, String token) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .timeout(Duration.ofSeconds(8));
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return http.send(request.GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    private tools.jackson.databind.JsonNode result(HttpResponse<String> response) {
        assertThat(response.statusCode()).withFailMessage(response.body()).isEqualTo(200);
        return json.readTree(response.body()).path("result");
    }
}
