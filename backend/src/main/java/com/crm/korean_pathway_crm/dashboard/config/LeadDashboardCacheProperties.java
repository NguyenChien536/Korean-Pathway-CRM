package com.crm.korean_pathway_crm.dashboard.config;

import jakarta.validation.constraints.Max;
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
@ConfigurationProperties(prefix = "app.dashboard.cache")
public class LeadDashboardCacheProperties {
    private boolean enabled;
    @Min(1)
    @Max(300)
    private long ttlSeconds = 30;
    @NotBlank
    private String keyPrefix = "crm:dashboard:leads:v1";
}
