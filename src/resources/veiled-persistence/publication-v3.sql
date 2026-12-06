ALTER TABLE publication_requirement ADD CONSTRAINT publication_requirement_kind CHECK
    (artifact_kind IN ('ACOUSTIC', 'NAVIGATION', 'MATCH_TEMPLATE', 'MAP_DEFINITION', 'RUNTIME_PREP', 'OPTICAL'));
ALTER TABLE veiled_schema ADD CONSTRAINT source_schema_version CHECK (schema_version = 5);
