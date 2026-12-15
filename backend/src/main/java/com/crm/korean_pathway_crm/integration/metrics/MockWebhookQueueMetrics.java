package com.crm.korean_pathway_crm.integration.metrics;

import com.crm.korean_pathway_crm.integration.repository.IntegrationEventRepository;
import com.crm.korean_pathway_crm.integration.repository.IntegrationEventRepository.QueueSnapshot;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;
import java.util.function.ToDoubleFunction;

@Component
@Profile("dev")
@Slf4j
public class MockWebhookQueueMetrics {
    private final IntegrationEventRepository inbox;
    private volatile QueueSnapshot snapshot;
    private volatile boolean refreshFailed;

    public MockWebhookQueueMetrics(IntegrationEventRepository inbox, MeterRegistry registry) {
        this.inbox = inbox;
        registerCount(registry, "ready", QueueSnapshot::ready);
        registerCount(registry, "retry_waiting", QueueSnapshot::retryWaiting);
        registerCount(registry, "processing", QueueSnapshot::processing);
        registerCount(registry, "lease_expired", QueueSnapshot::leaseExpired);
        registerCount(registry, "review", QueueSnapshot::review);
        registerCount(registry, "dead", QueueSnapshot::dead);
        Gauge.builder("crm.webhook.queue.oldest.ready.seconds", this,
                        metrics -> metrics.read(QueueSnapshot::oldestReadySeconds))
                .baseUnit("seconds")
                .register(registry);
        Gauge.builder("crm.webhook.queue.snapshot.available", this,
                        metrics -> metrics.snapshot != null && !metrics.refreshFailed ? 1 : 0)
                .register(registry);
    }

    @Scheduled(fixedDelay = 5, timeUnit = TimeUnit.SECONDS)
    public void refresh() {
        try {
            snapshot = inbox.readMockQueueSnapshot();
            refreshFailed = false;
        } catch (DataAccessException exception) {
            if (!refreshFailed) {
                log.warn("Could not refresh webhook queue metrics: {}", exception.getClass().getSimpleName());
            }
            // Giữ mẫu trước đó, đánh dấu unavailable để phân biệt với hàng chờ rỗng.
            refreshFailed = true;
        }
    }

    private void registerCount(MeterRegistry registry, String queue, ToDoubleFunction<QueueSnapshot> value) {
        Gauge.builder("crm.webhook.queue.events", this, metrics -> metrics.read(value))
                .tag("queue", queue)
                .register(registry);
    }

    private double read(ToDoubleFunction<QueueSnapshot> value) {
        QueueSnapshot current = snapshot;
        return current == null ? Double.NaN : value.applyAsDouble(current);
    }
}
