package com.crm.korean_pathway_crm.auth.config;

import com.crm.korean_pathway_crm.auth.filter.LoginRateLimitFilter;
import com.crm.korean_pathway_crm.auth.service.LoginRateLimitService;
import com.crm.korean_pathway_crm.auth.service.AccessTokenRevocationService;
import com.crm.korean_pathway_crm.user.repository.UserRepository;
import com.crm.korean_pathway_crm.user.entity.User;
import com.crm.korean_pathway_crm.user.dto.response.ApiResponse;
import com.crm.korean_pathway_crm.role.enums.RoleStatus;
import com.crm.korean_pathway_crm.role.repository.RoleRepository;
import com.crm.korean_pathway_crm.exception.ErrorCode;
import com.crm.korean_pathway_crm.integration.controller.MockLeadWebhookController;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletResponse;
import io.micrometer.core.instrument.MeterRegistry;
import tools.jackson.databind.json.JsonMapper;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.oauth2.server.resource.web.BearerTokenResolver;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;

import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.Set;
import java.util.Collection;
import java.util.ArrayList;
import java.util.LinkedHashSet;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity
@EnableConfigurationProperties(JwtProperties.class)
public class SecurityConfig {
    @Bean
    public LoginRateLimitFilter loginRateLimitFilter(LoginRateLimitService service,
                                                      LoginRateLimitProperties properties,
                                                      JsonMapper json, MeterRegistry metrics) {
        return new LoginRateLimitFilter(service, properties, json, metrics);
    }

    @Bean
    public FilterRegistrationBean<LoginRateLimitFilter> loginRateLimitFilterRegistration(LoginRateLimitFilter filter) {
        // Filter chỉ chạy trong SecurityFilterChain, tránh Spring Boot đăng ký thêm ở servlet container.
        FilterRegistrationBean<LoginRateLimitFilter> registration = new FilterRegistrationBean<>(filter);
        registration.setEnabled(false);
        return registration;
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(10);
    }

    @Bean
    public JwtDecoder jwtDecoder(JwtProperties properties, AccessTokenRevocationService accessTokenRevocations,
                                 UserRepository users) {
        byte[] keyBytes = properties.signingKeyBytes();
        NimbusJwtDecoder decoder = NimbusJwtDecoder
                .withSecretKey(new SecretKeySpec(keyBytes, "HmacSHA512"))
                .macAlgorithm(MacAlgorithm.HS512)
                .build();

        OAuth2TokenValidator<Jwt> notRevoked = token -> {
            if (token.getExpiresAt() == null || token.getIssuedAt() == null
                    || token.getId() == null || token.getId().isBlank()
                    || accessTokenRevocations.isRevoked(token.getId())) {
                return OAuth2TokenValidatorResult.failure(
                        new OAuth2Error("invalid_token", "Token is missing required claims or has been revoked", null));
            }
            return OAuth2TokenValidatorResult.success();
        };
        OAuth2TokenValidator<Jwt> currentAccount = token -> {
            UUID userId;
            try {
                userId = UUID.fromString(token.getSubject());
            } catch (IllegalArgumentException | NullPointerException exception) {
                return invalidSession();
            }
            User user = users.findWithRoleById(userId).orElse(null);
            LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
            if (user == null || !user.isActive() || user.getRole() == null
                    || user.getRole().getStatus() != RoleStatus.ACTIVE
                    || (user.getLockedUntil() != null && user.getLockedUntil().isAfter(now))) {
                return invalidSession();
            }
            String credentialVersion = user.getPasswordChangedAt() == null ? "" : user.getPasswordChangedAt().toString();
            if (!credentialVersion.equals(token.getClaimAsString("passwordChangedAt"))
                    || !user.getRole().getId().toString().equals(token.getClaimAsString("roleId"))
                    || !("ROLE_" + user.getRole().getCode()).equals(token.getClaimAsString("scope"))) {
                return invalidSession();
            }
            return OAuth2TokenValidatorResult.success();
        };
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                new JwtTimestampValidator(Duration.ZERO),
                new JwtIssuerValidator(properties.getIssuer()),
                notRevoked,
                currentAccount));
        return decoder;
    }

    private OAuth2TokenValidatorResult invalidSession() {
        return OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token", "Session is no longer valid", null));
    }

    @Bean
    public BearerTokenResolver bearerTokenResolver() {
        DefaultBearerTokenResolver resolver = new DefaultBearerTokenResolver();
        Set<String> credentialEndpoints = Set.of("/api/v1/auth/token", "/api/v1/auth/refresh", "/api/v1/auth/logout");
        return request -> {
            // Refresh uses its body credential; logout verifies even expired access tokens in the service.
            if ("POST".equals(request.getMethod()) && credentialEndpoints.contains(request.getServletPath())) {
                return null;
            }
            return resolver.resolve(request);
        };
    }

    @Bean
    public AuthenticationEntryPoint authenticationEntryPoint(JsonMapper json) {
        return (request, response, exception) -> {
            response.setHeader("WWW-Authenticate", "Bearer");
            writeError(response, ErrorCode.INVALID_ACCESS_TOKEN, json);
        };
    }

    @Bean
    public AccessDeniedHandler accessDeniedHandler(JsonMapper json) {
        return (request, response, exception) -> writeError(response, ErrorCode.ACCESS_DENIED, json);
    }

    private void writeError(HttpServletResponse response, ErrorCode error, JsonMapper json) throws IOException {
        response.setStatus(error.getHttpStatus().value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        response.getWriter().write(json.writeValueAsString(ApiResponse.<Void>builder()
                .code(error.getCode()).message(error.getMessage()).build()));
    }

    @Bean
    public JwtAuthenticationConverter jwtAuthenticationConverter(RoleRepository roles) {
        JwtGrantedAuthoritiesConverter authorities = new JwtGrantedAuthoritiesConverter();
        authorities.setAuthorityPrefix("");
        Converter<Jwt, Collection<GrantedAuthority>> permissionAwareAuthorities = jwt -> {
            Set<GrantedAuthority> resolved = new LinkedHashSet<>(authorities.convert(jwt));
            try {
                UUID roleId = UUID.fromString(jwt.getClaimAsString("roleId"));
                roles.findPermissionCodesByRoleId(roleId).stream()
                        .map(SimpleGrantedAuthority::new)
                        .forEach(resolved::add);
            } catch (IllegalArgumentException | NullPointerException exception) {
                // The JWT validator rejects malformed/missing role claims before conversion.
            }
            return new ArrayList<>(resolved);
        };
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(permissionAwareAuthorities);
        return converter;
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http, JwtAuthenticationConverter converter,
                                                  BearerTokenResolver resolver, AuthenticationEntryPoint entryPoint,
                                                  AccessDeniedHandler deniedHandler,
                                                  LoginRateLimitFilter loginRateLimitFilter,
                                                  Environment environment) throws Exception {
        boolean mockWebhookEnabled = environment.matchesProfiles("dev")
                && environment.getProperty("integration.mock-webhook.enabled", Boolean.class, false);
        http
                .addFilterBefore(loginRateLimitFilter, BearerTokenAuthenticationFilter.class)
                .csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(authorize -> {
                    authorize.dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                            .requestMatchers(HttpMethod.POST,
                                    "/api/v1/auth/token", "/api/v1/auth/refresh", "/api/v1/auth/logout").permitAll()
                            .requestMatchers("/swagger-ui/**", "/swagger-ui.html", "/v3/api-docs/**", "/actuator/health").permitAll();
                    authorize.requestMatchers("/actuator/metrics", "/actuator/metrics/**")
                            .hasRole("SYSTEM_ADMIN");
                    if (mockWebhookEnabled) {
                        authorize.requestMatchers(HttpMethod.POST, MockLeadWebhookController.PATH).permitAll();
                    }
                    authorize.anyRequest().authenticated();
                })
                .exceptionHandling(errors -> errors.authenticationEntryPoint(entryPoint).accessDeniedHandler(deniedHandler))
                .oauth2ResourceServer(resourceServer -> resourceServer
                        .bearerTokenResolver(resolver)
                        .authenticationEntryPoint(entryPoint)
                        .accessDeniedHandler(deniedHandler)
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(converter)));
        return http.build();
    }
}
