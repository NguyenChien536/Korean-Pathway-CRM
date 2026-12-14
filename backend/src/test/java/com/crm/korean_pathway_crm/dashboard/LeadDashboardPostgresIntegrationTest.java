package com.crm.korean_pathway_crm.dashboard;

import com.crm.korean_pathway_crm.role.repository.RoleRepository;
import com.crm.korean_pathway_crm.user.entity.User;
import com.crm.korean_pathway_crm.user.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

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
    @Autowired Environment environment;
    @Autowired JdbcTemplate jdbc;
    @Autowired RoleRepository roles;
    @Autowired UserRepository users;
    @Autowired PasswordEncoder encoder;

    private final HttpClient http = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();
    private String baseUrl;

    @BeforeEach
    void configureUrl() {
        baseUrl = "http://127.0.0.1:" + environment.getRequiredProperty("local.server.port") + "/crm-korean/api/v1";
    }

    @Test
    void countsOnlyVisibleLeadsWithinInclusiveUtcDatesAndUsesCurrentStatus() throws Exception {
        lead("2035-04-01 00:00:00", "NEW", "OPEN", false, false);
        lead("2035-04-02 23:59:59.999999", "CONTACTED", "OPEN", false, false);
        lead("2035-04-02 12:00:00", "WON", "CONVERTED", false, false);
        lead("2035-03-31 23:59:59.999999", "NEW", "OPEN", false, false);
        lead("2035-04-03 00:00:00", "NEW", "OPEN", false, false);
        lead("2035-04-02 12:00:00", "NEW", "OPEN", true, false);
        lead("2035-04-02 12:00:00", "NEW", "OPEN", false, true);

        var response = dashboard("?from=2035-04-01&to=2035-04-02", login("MANAGER"));
        assertThat(response.statusCode()).isEqualTo(200);
        var result = json.readTree(response.body()).path("result");
        assertThat(result.path("totalLeads").asLong()).isEqualTo(3L);
        assertThat(result.path("openLeads").asLong()).isEqualTo(2L);
        var stages = result.path("stages");
        assertThat(stages.size()).isEqualTo(3);
        assertThat(stages.get(0).path("stageCode").asText()).isEqualTo("NEW");
        assertThat(stages.get(1).path("stageCode").asText()).isEqualTo("CONTACTED");
        assertThat(stages.get(2).path("stageCode").asText()).isEqualTo("WON");
        assertThat(stages.get(2).path("totalLeads").asLong()).isEqualTo(1L);
        assertThat(stages.get(2).path("openLeads").asLong()).isZero();
    }

    @Test
    void returnsZeroAndEmptyStageListWhenNoLeadMatches() throws Exception {
        var response = dashboard("?from=2035-05-01&to=2035-05-01", login("SYSTEM_ADMIN"));
        assertThat(response.statusCode()).isEqualTo(200);
        var result = json.readTree(response.body()).path("result");
        assertThat(result.path("totalLeads").asLong(-1)).isZero();
        assertThat(result.path("openLeads").asLong(-1)).isZero();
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

    private void lead(String createdAt, String stage, String status, boolean leadDeleted, boolean personDeleted) {
        LocalDateTime created = LocalDateTime.parse(createdAt.replace(' ', 'T'));
        LocalDateTime deleted = created.plusHours(1);
        UUID person = jdbc.queryForObject("""
                INSERT INTO persons (full_name, deleted_at) VALUES ('Synthetic Lead', ?) RETURNING id
                """, UUID.class, personDeleted ? deleted : null);
        jdbc.update("""
                INSERT INTO leads (person_id, pipeline_id, stage_id, status, created_at, deleted_at, converted_at)
                SELECT ?, p.id, s.id, ?, ?, ?, ?
                FROM pipelines p JOIN pipeline_stages s ON s.pipeline_id = p.id
                WHERE p.code = 'LEAD_DEFAULT' AND s.code = ?
                """, person, status, created, leadDeleted ? deleted : null,
                status.equals("CONVERTED") ? created.plusHours(1) : null, stage);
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
        var request = HttpRequest.newBuilder(URI.create(baseUrl + "/dashboard/leads" + query))
                .timeout(Duration.ofSeconds(8));
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return http.send(request.GET().build(), HttpResponse.BodyHandlers.ofString());
    }
}
