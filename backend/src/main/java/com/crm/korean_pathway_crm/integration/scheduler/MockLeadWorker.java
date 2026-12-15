package com.crm.korean_pathway_crm.integration.scheduler;

import com.crm.korean_pathway_crm.exception.AppException;
import com.crm.korean_pathway_crm.integration.repository.IntegrationEventRepository;
import com.crm.korean_pathway_crm.integration.repository.IntegrationEventRepository.Claim;
import com.crm.korean_pathway_crm.integration.service.MockLeadEventProcessor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

@Component
@Profile("dev")
@ConditionalOnProperty(name = "integration.mock-webhook.worker-enabled", havingValue = "true")
@RequiredArgsConstructor
@Slf4j
public class MockLeadWorker {
    private final IntegrationEventRepository inbox;
    private final MockLeadEventProcessor processor;

    @Scheduled(fixedDelay = 2, timeUnit = TimeUnit.SECONDS)
    public void processBatch() {
        for (int i = 0; i < 20; i++) {
            Claim claim = inbox.claimNextMockEvent().orElse(null);
            if (claim == null) {
                return;
            }
            if (claim.exhausted()) {
                log.warn("Mock webhook event {} exhausted its lease after attempt {}", claim.id(), claim.attempt());
                continue;
            }
            try {
                processor.process(claim);
            } catch (RuntimeException exception) {
                // Transaction nghiệp vụ đã rollback. Ghi lịch thử lại bằng giao dịch riêng.
                String code = exception instanceof AppException appException
                        ? appException.getErrorCode().name() : "PROCESSING_FAILED";
                inbox.recordFailure(claim, code);
                log.warn("Mock webhook event {} failed on attempt {} with code {}", claim.id(), claim.attempt(), code);
            }
        }
    }
}
