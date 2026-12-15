package com.crm.korean_pathway_crm.integration.controller;

import com.crm.korean_pathway_crm.exception.AppException;
import com.crm.korean_pathway_crm.exception.ErrorCode;
import com.crm.korean_pathway_crm.integration.dto.request.MockLeadWebhookRequest;
import com.crm.korean_pathway_crm.integration.dto.response.MockLeadWebhookResponse;
import com.crm.korean_pathway_crm.integration.metrics.MockWebhookMetrics;
import com.crm.korean_pathway_crm.integration.service.MockLeadWebhookService;
import com.crm.korean_pathway_crm.user.dto.response.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Validator;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectReader;
import tools.jackson.databind.json.JsonMapper;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;

@RestController
@Profile("dev")
@ConditionalOnProperty(name = "integration.mock-webhook.enabled", havingValue = "true")
@Slf4j
public class MockLeadWebhookController {
    public static final String PATH = "/api/v1/webhooks/mock/leads";
    private static final int MAX_BODY_BYTES = 8 * 1024;
    private static final String HMAC_ALGORITHM = "HmacSHA256";

    private final MockLeadWebhookService service;
    private final ObjectReader requestReader;
    private final Validator validator;
    private final SecretKeySpec signingKey;
    private final MockWebhookMetrics metrics;

    public MockLeadWebhookController(MockLeadWebhookService service, JsonMapper json, Validator validator,
                                     MockWebhookMetrics metrics,
                                     @Value("${integration.mock-webhook.secret}") String secret) {
        if (secret.isBlank()) {
            throw new IllegalStateException("MOCK_WEBHOOK_SECRET must be set when the mock webhook is enabled");
        }
        this.service = service;
        this.requestReader = json.readerFor(MockLeadWebhookRequest.class)
                .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
        this.validator = validator;
        this.signingKey = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), HMAC_ALGORITHM);
        this.metrics = metrics;
    }

    @PostMapping(path = PATH, consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ApiResponse<MockLeadWebhookResponse>> receive(
            @RequestHeader(value = "X-Webhook-Signature", required = false) String signature,
            HttpServletRequest httpRequest
    ) throws IOException {
        byte[] body = httpRequest.getInputStream().readNBytes(MAX_BODY_BYTES + 1);
        if (body.length > MAX_BODY_BYTES) {
            throw new AppException(ErrorCode.INVALID_REQUEST);
        }

        // Ký đúng byte nhận được. Đọc JSON sau khi chữ ký đã được xác thực.
        verifySignature(signature, body);
        MockLeadWebhookRequest request;
        try {
            request = requestReader.readValue(body);
        } catch (JacksonException exception) {
            throw new AppException(ErrorCode.INVALID_REQUEST);
        }
        if (request == null || !validator.validate(request).isEmpty()) {
            throw new AppException(ErrorCode.INVALID_REQUEST);
        }

        MockLeadWebhookResponse result = service.receive(request);
        // Service đã commit. requestId có sẵn trong MDC của luồng HTTP.
        metrics.accepted(result.duplicate());
        log.info("Mock webhook accepted: eventId={} duplicate={}", result.eventId(), result.duplicate());
        return ResponseEntity.accepted().body(ApiResponse.<MockLeadWebhookResponse>builder().result(result).build());
    }

    private void verifySignature(String signature, byte[] body) {
        if (signature == null || signature.length() != 64) {
            throw new AppException(ErrorCode.ACCESS_DENIED);
        }
        byte[] providedSignature;
        try {
            providedSignature = HexFormat.of().parseHex(signature);
        } catch (IllegalArgumentException exception) {
            throw new AppException(ErrorCode.ACCESS_DENIED);
        }

        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(signingKey);
            if (!MessageDigest.isEqual(mac.doFinal(body), providedSignature)) {
                throw new AppException(ErrorCode.ACCESS_DENIED);
            }
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("Could not verify the mock webhook signature", exception);
        }
    }
}
