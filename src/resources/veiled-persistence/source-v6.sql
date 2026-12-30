ALTER TABLE source_link_current ADD COLUMN preference VARCHAR(16) DEFAULT 'NORMAL' NOT NULL;
ALTER TABLE source_link_version ADD COLUMN preference VARCHAR(16) DEFAULT 'NORMAL' NOT NULL;
ALTER TABLE veiled_schema ADD CONSTRAINT source_schema_version CHECK (schema_version = 6);
