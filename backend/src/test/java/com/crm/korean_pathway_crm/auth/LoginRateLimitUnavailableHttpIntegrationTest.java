package com.crm.korean_pathway_crm.auth;

import com.crm.korean_pathway_crm.auth.dto.AuthenticationRequest;
import com.crm.korean_pathway_crm.auth.service.AuthenticationService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

// Socket có mở cổng nhưng không trả lời Redis handshake: kiểm tra timeout thật, không dừng Redis của người dùng.
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=jdbc:h2:mem:login_rate_unavailable;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "app.rate-limit.login.enabled=true",
        "spring.data.redis.host=127.0.0.1",
        "spring.data.redis.connect-timeout=100ms",
        "spring.data.redis.timeout=100ms"
})
@ActiveProfiles("test")
class LoginRateLimitUnavailableHttpIntegrationTest {
    private static final ServerSocket SILENT_ENDPOINT = silentEndpoint();
    @Autowired Environment environment;
    @MockitoSpyBean AuthenticationService authentication;

    @DynamicPropertySource
    static void port(DynamicPropertyRegistry registry) {
        registry.add("spring.data.redis.port", SILENT_ENDPOINT::getLocalPort);
    }

    @AfterAll
    static void closeEndpoint() throws IOException { SILENT_ENDPOINT.close(); }

    @Test
    @Timeout(15)
    void unresponsiveRedisReturns503BeforeAnyCredentialCheck() throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:"
                        + environment.getRequiredProperty("local.server.port") + "/crm-korean/api/v1/auth/token"))
                .timeout(Duration.ofSeconds(10)).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"username\":\"network-test\",\"password\":\"Password1!\"}"))
                .build();
        var response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).withFailMessage(response.body()).isEqualTo(503);
        assertThat(JsonMapper.builder().build().readTree(response.body()).get("code").asInt()).isEqualTo(9011);
        assertThat(response.headers().firstValue("Cache-Control")).hasValue("no-store");
        assertThat(response.headers().firstValue("X-Request-Id")).isPresent();
        verify(authentication, never()).authenticate(any(AuthenticationRequest.class));
    }

    private static ServerSocket silentEndpoint() {
        try { return new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")); }
        catch (IOException exception) { throw new IllegalStateException("Cannot create test endpoint", exception); }
    }
}
