-- Phase 5: typed runtime settings, immutable change history and bounded training-window indexes.

CREATE TABLE ai_setting (
  setting_key text PRIMARY KEY,
  setting_value text NOT NULL,
  default_value text NOT NULL,
  data_type text NOT NULL CHECK (data_type IN ('INTEGER','DECIMAL','BOOLEAN','DURATION','CRON','TIME_ZONE','ENUM')),
  minimum_value text,
  maximum_value text,
  allowed_values jsonb,
  setting_group text NOT NULL,
  description text NOT NULL,
  impact text NOT NULL,
  updated_at timestamptz,
  updated_by bigint REFERENCES app_user(id) ON DELETE SET NULL,
  version bigint NOT NULL DEFAULT 0 CHECK (version >= 0)
);

CREATE TABLE ai_setting_history (
  id bigserial PRIMARY KEY,
  setting_key text NOT NULL REFERENCES ai_setting(setting_key),
  old_value text NOT NULL,
  new_value text NOT NULL,
  action text NOT NULL CHECK (action IN ('UPDATED','RESET','PAUSED','RESUMED')),
  reason text NOT NULL CHECK (length(trim(reason)) BETWEEN 1 AND 500),
  changed_at timestamptz NOT NULL DEFAULT now(),
  actor_id bigint REFERENCES app_user(id) ON DELETE SET NULL
);

ALTER TABLE ai_training_dataset ADD COLUMN effective_configuration jsonb;
ALTER TABLE ai_training_dataset ADD COLUMN training_window_start timestamptz;
ALTER TABLE ai_training_dataset ADD COLUMN training_window_end timestamptz;

CREATE INDEX ai_setting_history_key_time
  ON ai_setting_history(setting_key,changed_at DESC,id DESC);
CREATE INDEX ai_risk_snapshot_window
  ON ai_risk_snapshot(at,customer_id);
CREATE INDEX ai_order_observation_training_window
  ON ai_order_observation(created_at,customer_id,observed_at);
CREATE INDEX ai_capture_run_window ON ai_capture_run(at);

INSERT INTO ai_schema_migration(version) VALUES (12) ON CONFLICT DO NOTHING;
