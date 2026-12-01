-- Phase 3 AI model registry: reproducible evaluation manifests and future activation metadata.

ALTER TABLE ai_model ADD COLUMN incumbent_metrics text;
ALTER TABLE ai_model ADD COLUMN feature_schema_version integer;
ALTER TABLE ai_model ADD COLUMN outcome_semantics text;
CREATE INDEX ai_model_registry_timeline ON ai_model(trained_at DESC,version DESC);

ALTER TABLE ai_model_activation ADD COLUMN actor_id bigint REFERENCES app_user(id) ON DELETE SET NULL;
ALTER TABLE ai_model_activation ADD COLUMN action_type text;
ALTER TABLE ai_model_activation ADD CONSTRAINT ai_model_activation_action_type_check
  CHECK (action_type IS NULL OR action_type IN ('AUTOMATIC_PROMOTION','MANUAL_ACTIVATION','ROLLBACK'));

ALTER TABLE ai_training_dataset ADD COLUMN feature_schema_version integer;
ALTER TABLE ai_training_dataset ADD COLUMN feature_names jsonb;
ALTER TABLE ai_training_dataset ADD COLUMN outcome_semantics text;
ALTER TABLE ai_training_dataset ADD COLUMN training_class_distribution text;
ALTER TABLE ai_training_dataset ADD COLUMN evaluation_class_distribution text;
ALTER TABLE ai_training_dataset ADD COLUMN evaluation_manifest_complete boolean NOT NULL DEFAULT false;
CREATE INDEX ai_training_dataset_registry_timeline
  ON ai_training_dataset(created_at DESC,fingerprint DESC);

CREATE TABLE ai_training_dataset_example (
  dataset_fingerprint text NOT NULL REFERENCES ai_training_dataset(fingerprint) ON DELETE CASCADE,
  example_index integer NOT NULL CHECK (example_index >= 0),
  snapshot_at timestamptz NOT NULL,
  partition text NOT NULL CHECK (partition IN ('TRAINING','EVALUATION')),
  label integer NOT NULL CHECK (label BETWEEN 0 AND 2),
  features jsonb NOT NULL,
  PRIMARY KEY(dataset_fingerprint,example_index)
);
CREATE INDEX ai_training_dataset_example_partition
  ON ai_training_dataset_example(dataset_fingerprint,partition,example_index);

-- Historical rows remain nullable/unavailable because actors, manifests and comparison metrics
-- cannot be reconstructed without inventing facts.
INSERT INTO ai_schema_migration(version) VALUES (10) ON CONFLICT DO NOTHING;
