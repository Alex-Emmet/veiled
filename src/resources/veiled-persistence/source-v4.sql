ALTER TABLE veiled_schema ADD CONSTRAINT source_schema_version CHECK (schema_version = 4);
ALTER TABLE source_revision ADD COLUMN created_at TIMESTAMP WITH TIME ZONE;
ALTER TABLE source_revision ALTER COLUMN created_at SET DEFAULT CURRENT_TIMESTAMP;
