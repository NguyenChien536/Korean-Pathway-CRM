ALTER TABLE integration_events
    ADD COLUMN attempts integer NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    ADD COLUMN next_attempt_at timestamp(6) without time zone NOT NULL DEFAULT (CURRENT_TIMESTAMP AT TIME ZONE 'UTC'),
    ADD COLUMN lease_until timestamp(6) without time zone,
    ADD COLUMN processed_at timestamp(6) without time zone,
    ADD COLUMN last_error_code varchar(80),
    ADD COLUMN lead_id uuid REFERENCES leads(id) ON DELETE SET NULL,
    ADD COLUMN activity_id uuid REFERENCES activities(id) ON DELETE SET NULL;

CREATE INDEX ix_integration_events_ready
    ON integration_events (provider, next_attempt_at, received_at, id)
    WHERE state IN ('PENDING', 'RETRY');

CREATE INDEX ix_integration_events_expired_lease
    ON integration_events (provider, lease_until)
    WHERE state = 'PROCESSING';

INSERT INTO lead_sources (code, name) VALUES ('MOCK_WEBHOOK', 'Webhook mô phỏng');
