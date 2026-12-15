package com.crm.korean_pathway_crm.auth.filter;

import com.crm.korean_pathway_crm.auth.config.LoginRateLimitProperties;
import com.crm.korean_pathway_crm.auth.service.LoginRateLimitService;
import com.crm.korean_pathway_crm.exception.ErrorCode;
import com.crm.korean_pathway_crm.user.dto.response.ApiResponse;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** Chặn trước controller để request vượt hạn mức không phải kiểm tra password hoặc tạo token. */
@Slf4j
@RequiredArgsConstructor
public class LoginRateLimitFilter extends OncePerRequestFilter {
    public static final String METRIC_NAME = "crm.auth.login.rate.limit";
    private final LoginRateLimitService rateLimitService;
    private final LoginRateLimitProperties properties;
    private final JsonMapper json;
    private final MeterRegistry metrics;

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        // Servlet path không chứa context-path /crm-korean hoặc query string.
        return !"POST".equals(request.getMethod())
                || !"/api/v1/auth/token".equals(request.getServletPath());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        if (!properties.isEnabled()) {
            count("bypassed");
            filterChain.doFilter(request, response);
            return;
        }

        long retryAfterSeconds;
        try {
            // Môi trường hiện tại kết nối trực tiếp: không tin IP do client tự gửi trong header.
            retryAfterSeconds = rateLimitService.check(request.getRemoteAddr());
        } catch (DataAccessException | IllegalStateException exception) {
            count("unavailable");
            // Không log IP, body, password, token hoặc nội dung exception từ dependency.
            log.warn("Login rate-limit check failed: {}", exception.getClass().getSimpleName());
            writeError(response, ErrorCode.LOGIN_RATE_LIMIT_UNAVAILABLE);
            return;
        }

        if (retryAfterSeconds > 0) {
            count("blocked");
            response.setHeader(HttpHeaders.RETRY_AFTER, Long.toString(retryAfterSeconds));
            writeError(response, ErrorCode.LOGIN_RATE_LIMIT_EXCEEDED);
            return;
        }

        count("allowed");
        // Để ngoài try/catch: lỗi xử lý đăng nhập phía sau không phải lỗi của rate limiter.
        filterChain.doFilter(request, response);
    }

    private void count(String outcome) {
        // Chỉ có bốn outcome cố định; không gắn IP/username vào metric gây tăng cardinality.
        metrics.counter(METRIC_NAME, "outcome", outcome).increment();
    }

    private void writeError(HttpServletResponse response, ErrorCode error) throws IOException {
        // Exception trong filter không đi qua @RestControllerAdvice, nên tự trả cùng ApiResponse.
        response.setStatus(error.getHttpStatus().value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        response.setHeader(HttpHeaders.PRAGMA, "no-cache");
        response.getWriter().write(json.writeValueAsString(ApiResponse.<Void>builder()
                .code(error.getCode()).message(error.getMessage()).build()));
    }
}
