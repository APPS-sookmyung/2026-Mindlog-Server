-- A daily delivery reservation is independent from the card state and survives retries.
ALTER TABLE notification_deliveries
    ADD COLUMN delivery_date date,
    ADD COLUMN recipient_user_id bigint REFERENCES users(id) ON DELETE CASCADE,
    ADD COLUMN data_generation bigint,
    ADD COLUMN device_version timestamptz,
    ADD COLUMN device_fingerprint text;
CREATE UNIQUE INDEX ux_notification_delivery_day_device
    ON notification_deliveries(recipient_user_id,delivery_date,device_fingerprint)
    WHERE delivery_date IS NOT NULL AND device_fingerprint IS NOT NULL;
CREATE INDEX ix_notification_deliveries_pending ON notification_deliveries(id) WHERE status='pending';

-- Holds empty as well as populated batch snapshots; user_insights remains the per-kind data store.
CREATE TABLE report_batch_runs (
    user_id bigint NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    data_generation bigint NOT NULL,
    kind text NOT NULL CHECK(kind IN ('distortion_stats','situation_comparison','growth')),
    run_date date NOT NULL,
    status text NOT NULL CHECK(status IN ('processing','completed','failed')),
    period_start date,
    period_end date,
    snapshot jsonb,
    started_at timestamptz NOT NULL,
    completed_at timestamptz,
    PRIMARY KEY(user_id,data_generation,kind,run_date)
);
CREATE INDEX ix_report_batch_latest ON report_batch_runs(user_id,kind,run_date DESC) WHERE status='completed';

ALTER TABLE ai_jobs DROP CONSTRAINT ck_ai_jobs_kind;
ALTER TABLE ai_jobs ADD CONSTRAINT ck_ai_jobs_kind CHECK(kind IN ('before_rebuttal','after_analysis','diary_draft','record_insight','report_narrative'));
