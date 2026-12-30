package com.crm.korean_pathway_crm.integration.metrics;

import com.crm.korean_pathway_crm.integration.enums.WorkerOutcome;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Locale;

@Component
@Profile("dev")
@RequiredArgsConstructor
public class MockWebhookMetrics {
    private final MeterRegistry registry;

    public void accepted(boolean duplicate) {
        registry.counter("crm.webhook.accepted", "outcome", duplicate ? "duplicate" : "new").increment();
    }

    public Timer.Sample startAttempt() {
        return Timer.start(registry);
    }

    public void stopAttempt(Timer.Sample sample, WorkerOutcome outcome) {
        sample.stop(registry.timer("crm.webhook.worker.attempt", "outcome", tag(outcome)));
    }

    public void finished(WorkerOutcome outcome, Duration duration) {
        if (!duration.isNegative()) {
            registry.timer("crm.webhook.event.duration", "outcome", tag(outcome)).record(duration);
        }
    }

    public void exhaustedLease() {
        registry.counter("crm.webhook.worker.lease.exhausted").increment();
    }

    private String tag(WorkerOutcome outcome) {
        return outcome.name().toLowerCase(Locale.ROOT);
    }
}
