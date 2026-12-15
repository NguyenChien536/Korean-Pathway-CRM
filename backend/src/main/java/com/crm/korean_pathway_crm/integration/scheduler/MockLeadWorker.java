package com.crm.korean_pathway_crm.integration.scheduler;

import com.crm.korean_pathway_crm.exception.AppException;
import com.crm.korean_pathway_crm.integration.enums.WorkerOutcome;
import com.crm.korean_pathway_crm.integration.metrics.MockWebhookMetrics;
import com.crm.korean_pathway_crm.integration.repository.IntegrationEventRepository;
import com.crm.korean_pathway_crm.integration.repository.IntegrationEventRepository.Claim;
import com.crm.korean_pathway_crm.integration.service.MockLeadEventProcessor;
import com.crm.korean_pathway_crm.integration.service.MockLeadEventProcessor.ProcessingResult;
import io.micrometer.core.instrument.Timer;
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
    private final MockWebhookMetrics metrics;

    @Scheduled(fixedDelay = 2, timeUnit = TimeUnit.SECONDS)
    public void processBatch() {
        for (int i = 0; i < 20; i++) {
            Claim claim = inbox.claimNextMockEvent().orElse(null);
            if (claim == null) {
                return;
            }
            if (claim.exhausted()) {
                metrics.exhaustedLease();
                log.warn("Mock webhook lease exhausted: eventId={} attempt={}", claim.id(), claim.attempt());
                continue;
            }
            processClaim(claim);
        }
    }

    private void processClaim(Claim claim) {
        Timer.Sample sample = metrics.startAttempt();
        WorkerOutcome outcome = WorkerOutcome.ERROR;
        ProcessingResult result;
        try {
            result = processor.process(claim);
            outcome = result.outcome();
        } catch (RuntimeException exception) {
            // Transaction nghiệp vụ đã rollback. Ghi lịch thử lại bằng câu SQL riêng.
            String code = exception instanceof AppException appException
                    ? appException.getErrorCode().name() : "PROCESSING_FAILED";
            try {
                outcome = inbox.recordFailure(claim, code);
                log.warn("Mock webhook failed: eventId={} attempt={} outcome={} code={}",
                        claim.id(), claim.attempt(), outcome, code);
            } catch (RuntimeException persistenceError) {
                log.warn("Could not record webhook failure: eventId={} attempt={} error={}",
                        claim.id(), claim.attempt(), persistenceError.getClass().getSimpleName());
            }
            return;
        } finally {
            metrics.stopAttempt(sample, outcome);
        }
        // Khi processor trả về, kết quả đã commit. Lần giữ lease cũ không có điểm kết thúc.
        if (result.endToEnd() != null) {
            metrics.finished(result.outcome(), result.endToEnd());
        }
        log.info("Mock webhook handled: eventId={} attempt={} outcome={}", claim.id(), claim.attempt(), result.outcome());
    }
}
