CREATE TABLE integration_events (
                                    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
                                    provider VARCHAR(30) NOT NULL,
                                    account_id VARCHAR(100) NOT NULL,
                                    external_key VARCHAR(150) NOT NULL,
                                    event_metadata JSONB NOT NULL,
                                    state VARCHAR(20) NOT NULL DEFAULT 'PENDING',
                                    received_at TIMESTAMP(6) WITHOUT TIME ZONE NOT NULL
        DEFAULT (CURRENT_TIMESTAMP AT TIME ZONE 'UTC'),

                                    CONSTRAINT uq_integration_events_external_identity
                                        UNIQUE (provider, account_id, external_key),

                                    CONSTRAINT ck_integration_events_state
                                        CHECK (state IN ('PENDING', 'PROCESSING', 'DONE', 'RETRY', 'REVIEW', 'DEAD'))
);