package com.crm.korean_pathway_crm.auth.config;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;

@Getter
@Setter
@Component
@Validated
@ConfigurationProperties(prefix = "app.rate-limit.login")
public class LoginRateLimitProperties {
    // Giữ local/test chạy được khi chưa bật Redis rate limiting.
    private boolean enabled;
    @Min(1)
    private int maxRequests = 10;
    @Min(1)
    private long windowSeconds = 60;

    // Tách namespace giữa môi trường và các bài test dùng chung một Redis.
    @NotBlank
    private String keyPrefix = "crm:rate-limit:login:";
}
