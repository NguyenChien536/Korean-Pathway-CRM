package com.crm.korean_pathway_crm.auth.filter;

import com.crm.korean_pathway_crm.auth.config.LoginRateLimitProperties;
import com.crm.korean_pathway_crm.auth.service.LoginRateLimitService;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class LoginRateLimitFilterTest {
    private final LoginRateLimitService service = mock(LoginRateLimitService.class);
    private final LoginRateLimitProperties properties = new LoginRateLimitProperties();
    private final JsonMapper json = JsonMapper.builder().build();
    private final SimpleMeterRegistry metrics = new SimpleMeterRegistry();
    private final LoginRateLimitFilter filter = new LoginRateLimitFilter(service, properties, json, metrics);
    private final FilterChain chain = mock(FilterChain.class);

    @BeforeEach
    void enable() { properties.setEnabled(true); }

    @ParameterizedTest
    @CsvSource({"GET,/api/v1/auth/token", "OPTIONS,/api/v1/auth/token", "POST,/api/v1/auth/refresh",
            "POST,/api/v1/auth/logout", "POST,/api/v1/users", "GET,/actuator/health"})
    void unrelatedMethodsAndRoutesDoNotConsumeQuota(String method, String path) throws Exception {
        var request = request(method, path);
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, chain);
        verify(chain).doFilter(request, response);
        verifyNoInteractions(service);
    }

    @Test
    void disabledFilterBypassesRedis() throws Exception {
        properties.setEnabled(false);
        var request = request("POST", "/api/v1/auth/token");
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, chain);
        verifyNoInteractions(service);
        verify(chain).doFilter(request, response);
        assertThat(counter("bypassed")).isEqualTo(1);
    }

    @Test
    void usesSocketPeerAndAllowsRequestWithoutReadingBodyOrForwardedIp() throws Exception {
        var request = request("POST", "/api/v1/auth/token");
        request.setRemoteAddr("198.51.100.10");
        request.addHeader("X-Forwarded-For", "203.0.113.99");
        request.addHeader("Forwarded", "for=203.0.113.99");
        request.setContent("not-valid-json".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, chain);
        verify(service).check("198.51.100.10");
        verify(chain).doFilter(request, response);
        assertThat(counter("allowed")).isEqualTo(1);
    }

    @Test
    void blockedRequestHasRetryAfterAndDoesNotEnterControllerChain() throws Exception {
        when(service.check(any())).thenReturn(17L);
        var response = new MockHttpServletResponse();
        filter.doFilter(request("POST", "/api/v1/auth/token"), response, chain);
        assertThat(response.getStatus()).isEqualTo(429);
        assertThat(response.getHeader("Retry-After")).isEqualTo("17");
        assertThat(response.getHeader("Cache-Control")).isEqualTo("no-store");
        assertThat(json.readTree(response.getContentAsString()).get("code").asInt()).isEqualTo(9010);
        verifyNoInteractions(chain);
        assertThat(counter("blocked")).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"connection", "invalid-decision"})
    void unavailableLimiterFailsClosedWithoutSensitiveExceptionDetails(String kind) throws Exception {
        RuntimeException failure = kind.equals("connection")
                ? new DataAccessResourceFailureException("sensitive-internal-detail")
                : new IllegalStateException("sensitive-internal-detail");
        when(service.check(any())).thenThrow(failure);
        var response = new MockHttpServletResponse();
        filter.doFilter(request("POST", "/api/v1/auth/token"), response, chain);
        assertThat(response.getStatus()).isEqualTo(503);
        assertThat(response.getHeader("Cache-Control")).isEqualTo("no-store");
        assertThat(response.getHeader("Retry-After")).isNull();
        assertThat(json.readTree(response.getContentAsString()).get("code").asInt()).isEqualTo(9011);
        assertThat(response.getContentAsString()).doesNotContain("sensitive-internal-detail");
        verifyNoInteractions(chain);
        assertThat(counter("unavailable")).isEqualTo(1);
    }

    @Test
    void downstreamFailureIsNotMisreportedAsRedisUnavailable() throws Exception {
        doThrow(new ServletException("downstream-error")).when(chain).doFilter(any(), any());
        assertThatThrownBy(() -> filter.doFilter(request("POST", "/api/v1/auth/token"),
                new MockHttpServletResponse(), chain)).isInstanceOf(ServletException.class);
        assertThat(metrics.find(LoginRateLimitFilter.METRIC_NAME).tag("outcome", "unavailable").counter()).isNull();
    }

    private double counter(String outcome) {
        return metrics.get(LoginRateLimitFilter.METRIC_NAME).tag("outcome", outcome).counter().count();
    }

    private MockHttpServletRequest request(String method, String path) {
        var request = new MockHttpServletRequest(method, "/crm-korean" + path);
        request.setContextPath("/crm-korean");
        request.setServletPath(path);
        return request;
    }
}
