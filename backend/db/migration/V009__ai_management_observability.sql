-- Phase 2 AI management observability: CEO permission, durable audit and operational issues.

INSERT INTO permission(name) VALUES ('ai.manage') ON CONFLICT(name) DO NOTHING;

-- ai.manage is deliberately exclusive to CEO. Remove an accidental earlier grant before assigning it.
DELETE FROM role_permission rp
USING role r, permission p
WHERE rp.role_id=r.id AND rp.permission_id=p.id
  AND p.name='ai.manage' AND upper(r.name)<>'CEO';

INSERT INTO role_permission(role_id,permission_id)
SELECT r.id,p.id FROM role r CROSS JOIN permission p
WHERE upper(r.name)='CEO' AND p.name='ai.manage'
ON CONFLICT DO NOTHING;

CREATE TABLE ai_audit_event (
  id bigserial PRIMARY KEY,
  occurred_at timestamptz NOT NULL DEFAULT now(),
  event_type text NOT NULL CHECK (length(event_type) BETWEEN 1 AND 120),
  severity text NOT NULL CHECK (severity IN ('INFO','WARN','ERROR')),
  actor_id bigint REFERENCES app_user(id) ON DELETE SET NULL,
  correlation_id text,
  job_id uuid,
  model_id uuid,
  model_version text,
  customer_id bigint,
  status text,
  duration_ms bigint CHECK (duration_ms IS NULL OR duration_ms >= 0),
  details jsonb NOT NULL DEFAULT '{}'::jsonb
);
CREATE INDEX ai_audit_event_timeline ON ai_audit_event(occurred_at DESC,id DESC);
CREATE INDEX ai_audit_event_type_timeline ON ai_audit_event(event_type,occurred_at DESC,id DESC);

CREATE TABLE ai_system_issue (
  id bigserial PRIMARY KEY,
  area text NOT NULL CHECK (area IN ('CAPTURE','SNAPSHOT','ASSESSMENT','TRAINING','OTHER','SYSTEM')),
  error_message text NOT NULL CHECK (length(error_message) BETWEEN 1 AND 2000),
  occurred_at timestamptz NOT NULL DEFAULT now(),
  last_seen_at timestamptz NOT NULL DEFAULT now(),
  occurrence_count integer NOT NULL DEFAULT 1 CHECK (occurrence_count > 0),
  acknowledged_at timestamptz,
  acknowledged_by bigint REFERENCES app_user(id) ON DELETE SET NULL,
  resolved_at timestamptz,
  CHECK (acknowledged_at IS NULL OR acknowledged_at >= occurred_at),
  CHECK (resolved_at IS NULL OR resolved_at >= occurred_at)
);
CREATE INDEX ai_system_issue_open ON ai_system_issue(area,last_seen_at DESC,id DESC)
  WHERE resolved_at IS NULL;
CREATE INDEX ai_system_issue_timeline ON ai_system_issue(occurred_at DESC,id DESC);

CREATE INDEX ai_job_filter_timeline
  ON ai_job_execution(job_type,status,started_at DESC,id);

-- Persist the exact, cheap-to-read result of the latest eligibility decision.
ALTER TABLE ai_system_state ADD COLUMN eligibility_reason text;
ALTER TABLE ai_system_state ADD COLUMN eligibility_training_count integer;
ALTER TABLE ai_system_state ADD COLUMN eligibility_evaluation_count integer;
ALTER TABLE ai_system_state ADD COLUMN eligibility_class_distribution text;
ALTER TABLE ai_system_state ADD COLUMN eligibility_training_class_distribution text;
ALTER TABLE ai_system_state ADD COLUMN eligibility_evaluation_class_distribution text;

-- Preserve only facts already present in ai_system_state; do not invent older incidents.
INSERT INTO ai_system_issue(area,error_message,occurred_at,last_seen_at)
SELECT issue.area,left(issue.message,2000),state.updated_at,state.updated_at
FROM ai_system_state state
CROSS JOIN LATERAL (VALUES
  ('ASSESSMENT',state.assessment_error),
  ('CAPTURE',state.capture_error),
  ('SNAPSHOT',state.snapshot_error),
  ('TRAINING',state.training_error),
  ('OTHER',state.other_error),
  ('SYSTEM',state.persistent_error)
) issue(area,message)
WHERE issue.message IS NOT NULL AND btrim(issue.message)<>'';

INSERT INTO ai_schema_migration(version) VALUES (9) ON CONFLICT DO NOTHING;
