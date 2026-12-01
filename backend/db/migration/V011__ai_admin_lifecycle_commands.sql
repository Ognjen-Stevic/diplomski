-- Phase 4: durable CEO lifecycle commands, progress, idempotency and recovery metadata.

ALTER TABLE ai_job_execution DROP CONSTRAINT ai_job_execution_job_type_check;
ALTER TABLE ai_job_execution ADD CONSTRAINT ai_job_execution_job_type_check CHECK (job_type IN (
  'CAPTURE','SNAPSHOT','ASSESSMENT','ELIGIBILITY','TRAINING',
  'MANUAL_TRAINING','MODEL_ACTIVATION','MODEL_ROLLBACK','ASSESSMENT_REFRESH','QUEUE_RETRY'
));

ALTER TABLE ai_job_execution DROP CONSTRAINT ai_job_execution_status_check;
ALTER TABLE ai_job_execution ADD CONSTRAINT ai_job_execution_status_check CHECK (
  status IN ('QUEUED','RUNNING','COMPLETED','SKIPPED','FAILED','ABANDONED','MISSED')
);

ALTER TABLE ai_job_execution ADD COLUMN trigger_type text;
ALTER TABLE ai_job_execution ADD COLUMN actor_id bigint REFERENCES app_user(id) ON DELETE SET NULL;
ALTER TABLE ai_job_execution ADD COLUMN parent_job_id uuid REFERENCES ai_job_execution(id) ON DELETE SET NULL;
ALTER TABLE ai_job_execution ADD COLUMN progress_current bigint NOT NULL DEFAULT 0
  CHECK (progress_current >= 0);
ALTER TABLE ai_job_execution ADD COLUMN progress_total bigint
  CHECK (progress_total IS NULL OR progress_total >= 0);
ALTER TABLE ai_job_execution ADD COLUMN heartbeat_at timestamptz;
ALTER TABLE ai_job_execution ADD COLUMN idempotency_key text;
ALTER TABLE ai_job_execution ADD COLUMN command_payload jsonb;

ALTER TABLE ai_job_execution ADD CONSTRAINT ai_job_execution_trigger_check
  CHECK (trigger_type IS NULL OR trigger_type IN ('AUTOMATIC','MANUAL'));
ALTER TABLE ai_job_execution ADD CONSTRAINT ai_job_execution_idempotency_format
  CHECK (idempotency_key IS NULL OR length(idempotency_key) BETWEEN 8 AND 120);
ALTER TABLE ai_job_execution ADD CONSTRAINT ai_job_execution_progress_order
  CHECK (progress_total IS NULL OR progress_current <= progress_total);

CREATE UNIQUE INDEX ai_job_manual_idempotency
  ON ai_job_execution(actor_id,idempotency_key)
  WHERE trigger_type='MANUAL' AND idempotency_key IS NOT NULL;
CREATE INDEX ai_job_command_claim
  ON ai_job_execution(status,started_at,id)
  WHERE status='QUEUED';
CREATE INDEX ai_job_parent ON ai_job_execution(parent_job_id) WHERE parent_job_id IS NOT NULL;

ALTER TABLE ai_outbox_event ADD COLUMN manual_retry_count integer NOT NULL DEFAULT 0
  CHECK (manual_retry_count BETWEEN 0 AND 3);
ALTER TABLE ai_assessment_work ADD COLUMN manual_retry_count integer NOT NULL DEFAULT 0
  CHECK (manual_retry_count BETWEEN 0 AND 3);

INSERT INTO ai_schema_migration(version) VALUES (11) ON CONFLICT DO NOTHING;
