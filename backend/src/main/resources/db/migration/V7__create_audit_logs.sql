CREATE TABLE audit_logs (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    sequence_num BIGSERIAL NOT NULL UNIQUE,
    occurred_at TIMESTAMPTZ NOT NULL,
    event_type VARCHAR(64) NOT NULL,
    actor_email VARCHAR(255) NULL,
    actor_roles VARCHAR(100) NULL,
    target_type VARCHAR(64) NULL,
    target_id VARCHAR(100) NULL,
    outcome VARCHAR(20) NOT NULL,
    client_ip VARCHAR(64) NULL,
    details VARCHAR(500) NULL,
    prev_hash VARCHAR(64) NOT NULL,
    entry_hash VARCHAR(64) NOT NULL UNIQUE
);

CREATE INDEX idx_audit_logs_occurred_at ON audit_logs(occurred_at DESC);
CREATE INDEX idx_audit_logs_event_type ON audit_logs(event_type);
CREATE INDEX idx_audit_logs_actor_email ON audit_logs(actor_email);

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'slotwise_app') THEN
        REVOKE UPDATE, DELETE ON TABLE audit_logs FROM slotwise_app;
        GRANT SELECT, INSERT ON TABLE audit_logs TO slotwise_app;
        GRANT USAGE, SELECT ON SEQUENCE audit_logs_sequence_num_seq TO slotwise_app;
    END IF;
END
$$;
