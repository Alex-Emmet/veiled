CREATE TABLE map_catalog (
    map_id UUID PRIMARY KEY,
    draft_ordinal BIGINT NOT NULL CHECK (draft_ordinal >= 0),
    next_identity_order BIGINT NOT NULL CHECK (next_identity_order >= 0)
);
CREATE TABLE source_revision (
    map_id UUID NOT NULL REFERENCES map_catalog,
    ordinal BIGINT NOT NULL CHECK (ordinal >= 0),
    parent_ordinal BIGINT,
    identity_high_water BIGINT NOT NULL CHECK (identity_high_water >= -1),
    mutation_digest BINARY(32) NOT NULL,
    retained BOOLEAN NOT NULL,
    PRIMARY KEY (map_id, ordinal),
    FOREIGN KEY (map_id, parent_ordinal) REFERENCES source_revision
);
CREATE INDEX source_retained_revision ON source_revision (map_id, retained, ordinal);
CREATE TABLE source_retention_root (
    map_id UUID NOT NULL,
    root_kind VARCHAR(24) NOT NULL CHECK (root_kind IN ('PUBLISHED', 'RECOVERY', 'UNDO', 'EXPORT', 'PUBLICATION_INTENT', 'PUBLICATION')),
    root_id UUID NOT NULL,
    ordinal BIGINT NOT NULL,
    PRIMARY KEY (map_id, root_kind, root_id),
    FOREIGN KEY (map_id, ordinal) REFERENCES source_revision
);
CREATE INDEX source_retention_root_revision ON source_retention_root (map_id, ordinal);
CREATE TABLE source_identity (
    map_id UUID NOT NULL,
    object_id UUID NOT NULL,
    object_kind VARCHAR(16) NOT NULL CHECK (object_kind IN ('POINT', 'LINK', 'DESTINATION', 'APPROACH')),
    identity_order BIGINT NOT NULL CHECK (identity_order >= 0),
    created_ordinal BIGINT NOT NULL,
    PRIMARY KEY (map_id, object_id),
    UNIQUE (map_id, identity_order),
    FOREIGN KEY (map_id, created_ordinal) REFERENCES source_revision
);
CREATE INDEX source_identity_scan ON source_identity (map_id, object_kind, identity_order);
CREATE TABLE map_operation (
    map_id UUID NOT NULL REFERENCES map_catalog,
    operation_id UUID NOT NULL,
    actor_id UUID NOT NULL,
    payload_digest BINARY(32) NOT NULL,
    outcome_kind VARCHAR(16) NOT NULL CHECK (outcome_kind IN ('APPLIED', 'HEAD_CONFLICT', 'INVALID_EDIT')),
    observed_ordinal BIGINT NOT NULL,
    committed_ordinal BIGINT,
    PRIMARY KEY (map_id, operation_id),
    FOREIGN KEY (map_id, observed_ordinal) REFERENCES source_revision,
    FOREIGN KEY (map_id, committed_ordinal) REFERENCES source_revision,
    CHECK ((outcome_kind = 'APPLIED') = (committed_ordinal IS NOT NULL))
);
CREATE TABLE source_link_endpoint_current (
    map_id UUID NOT NULL,
    endpoint_id UUID NOT NULL,
    identity_order BIGINT NOT NULL,
    object_id UUID NOT NULL,
    PRIMARY KEY (map_id, endpoint_id, identity_order),
    FOREIGN KEY (map_id, endpoint_id) REFERENCES source_identity,
    FOREIGN KEY (map_id, object_id) REFERENCES source_identity
);
CREATE INDEX source_link_endpoint_owner ON source_link_endpoint_current (map_id, object_id);
CREATE TABLE source_link_endpoint_history (
    map_id UUID NOT NULL,
    endpoint_id UUID NOT NULL,
    identity_order BIGINT NOT NULL,
    object_id UUID NOT NULL,
    PRIMARY KEY (map_id, endpoint_id, identity_order),
    FOREIGN KEY (map_id, endpoint_id) REFERENCES source_identity,
    FOREIGN KEY (map_id, object_id) REFERENCES source_identity
);
CREATE TABLE source_approach_destination_history (
    map_id UUID NOT NULL,
    destination_id UUID NOT NULL,
    identity_order BIGINT NOT NULL,
    object_id UUID NOT NULL,
    PRIMARY KEY (map_id, destination_id, identity_order),
    FOREIGN KEY (map_id, destination_id) REFERENCES source_identity,
    FOREIGN KEY (map_id, object_id) REFERENCES source_identity
);
CREATE TABLE source_cell_history (
    map_id UUID NOT NULL,
    cell_x BIGINT NOT NULL,
    cell_y BIGINT NOT NULL,
    cell_z BIGINT NOT NULL,
    identity_order BIGINT NOT NULL,
    object_id UUID NOT NULL,
    PRIMARY KEY (map_id, cell_x, cell_y, cell_z, identity_order),
    FOREIGN KEY (map_id, object_id) REFERENCES source_identity
);
CREATE TABLE source_link_cell_current (
    map_id UUID NOT NULL,
    tile_level INT NOT NULL CHECK (tile_level BETWEEN 0 AND 8),
    cell_x BIGINT NOT NULL,
    cell_y BIGINT NOT NULL,
    cell_z BIGINT NOT NULL,
    identity_order BIGINT NOT NULL,
    object_id UUID NOT NULL,
    FOREIGN KEY (map_id, object_id) REFERENCES source_identity
);
CREATE UNIQUE INDEX source_link_cell_current_scan ON source_link_cell_current
    (map_id, tile_level, cell_x, cell_y, cell_z, identity_order);
CREATE INDEX source_link_cell_current_owner ON source_link_cell_current (map_id, object_id);
CREATE TABLE source_link_cell_history (
    map_id UUID NOT NULL,
    tile_level INT NOT NULL CHECK (tile_level BETWEEN 0 AND 8),
    cell_x BIGINT NOT NULL,
    cell_y BIGINT NOT NULL,
    cell_z BIGINT NOT NULL,
    identity_order BIGINT NOT NULL,
    object_id UUID NOT NULL,
    FOREIGN KEY (map_id, object_id) REFERENCES source_identity
);
CREATE UNIQUE INDEX source_link_cell_history_scan ON source_link_cell_history
    (map_id, tile_level, cell_x, cell_y, cell_z, identity_order);
