package com.crm.korean_pathway_crm.integration.repository;

import com.crm.korean_pathway_crm.integration.enums.WorkerOutcome;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class IntegrationEventRepository {
    private static final int MAX_ATTEMPTS = 3;
    private final JdbcTemplate jdbcTemplate;

    public int insertIfAbsent(
            UUID id,
            String provider,
            String accountId,
            String externalKey,
            String eventMetadataJson
    ) {
        String sql = """
            INSERT INTO integration_events (
                id, provider, account_id, external_key, event_metadata
            )
            VALUES (?, ?, ?, ?, CAST(? AS jsonb))
            ON CONFLICT (provider, account_id, external_key) DO NOTHING
            """;

        return jdbcTemplate.update(sql, id, provider, accountId, externalKey, eventMetadataJson);
    }

    public Optional<ExistingEvent> findExistingEvent(
            String provider, String accountId, String externalKey, String eventMetadataJson
    ) {
        String sql = """
                SELECT id, event_metadata = CAST(? AS jsonb) AS same_metadata
                FROM integration_events
                WHERE provider = ? AND account_id = ? AND external_key = ?
                """;

        return jdbcTemplate.query(sql, (row, rowNumber) -> new ExistingEvent(
                        row.getObject("id", UUID.class), row.getBoolean("same_metadata")),
                eventMetadataJson, provider, accountId, externalKey).stream().findFirst();
    }

    public record ExistingEvent(UUID id, boolean sameMetadata) {
    }

    public Optional<Claim> claimNextMockEvent() {
        // Một câu SQL nhận việc và cấp lease, rồi trả khóa hàng ngay khi commit.
        String sql = """
                WITH next_event AS (
                    SELECT id, attempts >= ? AS exhausted FROM integration_events
                    WHERE provider = 'MOCK'
                      AND ((state IN ('PENDING', 'RETRY') AND next_attempt_at <= (now() AT TIME ZONE 'UTC'))
                           OR (state = 'PROCESSING' AND lease_until <= (now() AT TIME ZONE 'UTC')))
                    ORDER BY received_at, id
                    LIMIT 1 FOR UPDATE SKIP LOCKED
                )
                UPDATE integration_events e
                SET state = CASE WHEN next_event.exhausted THEN 'DEAD' ELSE 'PROCESSING' END,
                    attempts = CASE WHEN next_event.exhausted THEN e.attempts ELSE e.attempts + 1 END,
                    lease_until = CASE WHEN NOT next_event.exhausted
                                       THEN (now() AT TIME ZONE 'UTC') + interval '60 seconds' END,
                    processed_at = CASE WHEN next_event.exhausted THEN (clock_timestamp() AT TIME ZONE 'UTC') END,
                    last_error_code = CASE WHEN next_event.exhausted THEN 'LEASE_EXPIRED' ELSE e.last_error_code END
                FROM next_event
                WHERE e.id = next_event.id
                RETURNING e.id, e.attempts, e.state
                """;
        return jdbcTemplate.query(sql, (row, rowNumber) -> new Claim(
                        row.getObject("id", UUID.class), row.getInt("attempts"), "DEAD".equals(row.getString("state"))),
                MAX_ATTEMPTS).stream().findFirst();
    }

    public Optional<MockEvent> lockClaimedEvent(Claim claim) {
        String sql = """
                SELECT event_metadata ->> 'fullName' AS full_name, event_metadata ->> 'phone' AS phone, received_at
                FROM integration_events
                WHERE id = ? AND state = 'PROCESSING' AND attempts = ?
                  AND lease_until > (now() AT TIME ZONE 'UTC')
                FOR UPDATE
                """;
        return jdbcTemplate.query(sql, (row, rowNumber) -> new MockEvent(
                        row.getString("full_name"), row.getString("phone"),
                        row.getObject("received_at", LocalDateTime.class)),
                claim.id(), claim.attempt()).stream().findFirst();
    }

    public LocalDateTime finish(Claim claim, UUID leadId, UUID activityId, String reviewReason) {
        String sql = """
                UPDATE integration_events
                SET state = ?, processed_at = (clock_timestamp() AT TIME ZONE 'UTC'), lease_until = NULL,
                    lead_id = ?, activity_id = ?, last_error_code = ?
                WHERE id = ? AND state = 'PROCESSING' AND attempts = ?
                RETURNING processed_at
                """;
        return jdbcTemplate.queryForObject(sql, (row, rowNumber) -> row.getObject(1, LocalDateTime.class),
                reviewReason == null ? "DONE" : "REVIEW",
                leadId, activityId, reviewReason, claim.id(), claim.attempt());
    }

    public WorkerOutcome recordFailure(Claim claim, String errorCode) {
        boolean exhausted = claim.attempt() >= MAX_ATTEMPTS;
        String sql = """
                UPDATE integration_events
                SET state = ?, last_error_code = ?, lease_until = NULL,
                    next_attempt_at = (now() AT TIME ZONE 'UTC') + (? * interval '1 second'),
                    processed_at = CASE WHEN ? THEN (clock_timestamp() AT TIME ZONE 'UTC') END
                WHERE id = ? AND state = 'PROCESSING' AND attempts = ?
                """;
        int updated = jdbcTemplate.update(sql, exhausted ? "DEAD" : "RETRY", errorCode,
                10 * claim.attempt(), exhausted, claim.id(), claim.attempt());
        if (updated == 0) {
            return WorkerOutcome.STALE;
        }
        return exhausted ? WorkerOutcome.DEAD : WorkerOutcome.RETRY;
    }

    public QueueSnapshot readMockQueueSnapshot() {
        // Dùng cùng mốc UTC cho tất cả điều kiện để số đếm nhất quán trong mỗi lần đọc.
        String sql = """
                WITH observed AS (
                    SELECT statement_timestamp() AT TIME ZONE 'UTC' AS observed_at
                ),
                queue AS (
                    SELECT state, received_at, observed_at, next_attempt_at, lease_until,
                           state IN ('PENDING', 'RETRY') AND next_attempt_at <= observed_at AS ready
                    FROM integration_events CROSS JOIN observed
                    WHERE provider = 'MOCK' AND state <> 'DONE'
                )
                SELECT count(*) FILTER (WHERE ready) AS ready,
                       count(*) FILTER (WHERE state = 'RETRY' AND next_attempt_at > observed_at) AS retry_waiting,
                       count(*) FILTER (WHERE state = 'PROCESSING' AND lease_until > observed_at) AS processing,
                       count(*) FILTER (WHERE state = 'PROCESSING' AND lease_until <= observed_at) AS lease_expired,
                       count(*) FILTER (WHERE state = 'REVIEW') AS review,
                       count(*) FILTER (WHERE state = 'DEAD') AS dead,
                       COALESCE(max(EXTRACT(EPOCH FROM observed_at - received_at)) FILTER (WHERE ready), 0)
                           AS oldest_ready_seconds
                FROM queue
                """;
        return jdbcTemplate.queryForObject(sql, (row, rowNumber) -> new QueueSnapshot(
                row.getLong("ready"), row.getLong("retry_waiting"), row.getLong("processing"),
                row.getLong("lease_expired"), row.getLong("review"), row.getLong("dead"),
                row.getDouble("oldest_ready_seconds")));
    }

    public record QueueSnapshot(long ready, long retryWaiting, long processing, long leaseExpired,
                                long review, long dead, double oldestReadySeconds) {
    }

    public record Claim(UUID id, int attempt, boolean exhausted) {
    }

    public record MockEvent(String fullName, String phone, LocalDateTime receivedAt) {
    }
}
