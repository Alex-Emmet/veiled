CREATE TABLE publication_intent (
    publication_id UUID PRIMARY KEY,
    actor_id UUID NOT NULL,
    map_id UUID NOT NULL,
    source_ordinal BIGINT NOT NULL,
    world_digest BINARY(32) NOT NULL,
    expected_head UUID,
    policy VARCHAR(16) NOT NULL CHECK (policy IN ('CURRENT_DRAFT', 'HISTORICAL')),
    state VARCHAR(16) NOT NULL CHECK (state IN ('PENDING', 'COMMITTED', 'HEAD_CONFLICT', 'SOURCE_CONFLICT', 'CANCELLED')),
    observed_head UUID,
    observed_draft BIGINT NOT NULL,
    UNIQUE (map_id, publication_id),
    FOREIGN KEY (map_id, source_ordinal) REFERENCES source_revision,
    FOREIGN KEY (map_id, observed_draft) REFERENCES source_revision
);
CREATE INDEX publication_pending_map ON publication_intent (map_id, state, publication_id);
CREATE TABLE publication_requirement (
    publication_id UUID NOT NULL REFERENCES publication_intent,
    artifact_kind VARCHAR(16) NOT NULL CHECK (artifact_kind IN ('ACOUSTIC', 'NAVIGATION', 'MATCH_TEMPLATE', 'MAP_DEFINITION')),
    format_version INT NOT NULL CHECK (format_version >= 1),
    compiler_identity VARCHAR(128) NOT NULL,
    semantic_digest BINARY(32) NOT NULL,
    validator_identity VARCHAR(128) NOT NULL,
    required BOOLEAN NOT NULL,
    PRIMARY KEY (publication_id, artifact_kind)
);
CREATE TABLE publication_blob (
    digest BINARY(32) PRIMARY KEY,
    byte_length BIGINT NOT NULL CHECK (byte_length > 0),
    media_kind VARCHAR(128) NOT NULL,
    collection_state VARCHAR(16) NOT NULL CHECK (collection_state IN ('LIVE', 'CLAIMED', 'QUARANTINED'))
);
CREATE INDEX publication_blob_collection ON publication_blob (collection_state, digest);
CREATE TABLE publication_artifact (
    publication_id UUID NOT NULL,
    artifact_kind VARCHAR(16) NOT NULL,
    blob_digest BINARY(32) NOT NULL REFERENCES publication_blob,
    validation_result BINARY(32) NOT NULL,
    binding_digest BINARY(32) NOT NULL,
    PRIMARY KEY (publication_id, artifact_kind),
    FOREIGN KEY (publication_id, artifact_kind) REFERENCES publication_requirement
);
CREATE INDEX publication_artifact_blob ON publication_artifact (blob_digest);
CREATE TABLE publication_manifest (
    publication_id UUID PRIMARY KEY REFERENCES publication_intent,
    unavailable_reason VARCHAR(512)
);
CREATE TABLE publication_head (
    map_id UUID PRIMARY KEY,
    publication_id UUID NOT NULL REFERENCES publication_manifest,
    FOREIGN KEY (map_id, publication_id) REFERENCES publication_intent (map_id, publication_id)
);
CREATE TABLE publication_blob_root (
    root_kind VARCHAR(16) NOT NULL CHECK (root_kind IN ('SOURCE', 'PACKAGE', 'EXPORT')),
    root_id UUID NOT NULL,
    blob_digest BINARY(32) NOT NULL REFERENCES publication_blob,
    PRIMARY KEY (root_kind, root_id, blob_digest)
);
CREATE INDEX publication_blob_root_digest ON publication_blob_root (blob_digest);
