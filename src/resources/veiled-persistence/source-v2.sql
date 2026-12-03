ALTER TABLE veiled_schema ADD CONSTRAINT source_schema_version CHECK (schema_version = 2);
ALTER TABLE source_identity ADD CONSTRAINT source_identity_kind CHECK
    (object_kind IN ('POINT', 'LINK', 'DESTINATION', 'APPROACH', 'ROUTING', 'CORRIDOR', 'CONTROL',
        'GATE', 'ENTRY_REGION', 'ENTRY_BINDING', 'ORIGIN_DOMAIN', 'ORIGIN_MEMBER', 'REQUIRED_ROUTE'));
CREATE INDEX source_approach_point ON source_approach_current (map_id, point_id, identity_order);
CREATE TABLE source_authored_owner_history (
    map_id UUID NOT NULL,
    object_kind VARCHAR(16) NOT NULL,
    owner_column VARCHAR(16) NOT NULL,
    owner_id UUID NOT NULL,
    identity_order BIGINT NOT NULL,
    object_id UUID NOT NULL,
    PRIMARY KEY (map_id, object_kind, owner_column, owner_id, identity_order),
    FOREIGN KEY (map_id, object_id) REFERENCES source_identity,
    FOREIGN KEY (map_id, owner_id) REFERENCES source_identity
);
CREATE TABLE source_control_sequence_history (
    map_id UUID NOT NULL,
    corridor_id UUID NOT NULL,
    sequence_key BIGINT NOT NULL,
    identity_order BIGINT NOT NULL,
    object_id UUID NOT NULL,
    PRIMARY KEY (map_id, corridor_id, sequence_key, identity_order),
    FOREIGN KEY (map_id, object_id) REFERENCES source_identity,
    FOREIGN KEY (map_id, corridor_id) REFERENCES source_identity
);
CREATE TABLE source_shape_span (
    map_id UUID NOT NULL,
    span_order BIGINT NOT NULL CHECK (span_order >= 0),
    kind VARCHAR(16) NOT NULL CHECK (kind IN ('CORRIDOR', 'ENTRY_REGION')),
    owner_id UUID NOT NULL,
    first_ordinal BIGINT NOT NULL,
    end_ordinal BIGINT,
    before_id UUID,
    after_id UUID,
    ax DOUBLE PRECISION NOT NULL,
    ay DOUBLE PRECISION NOT NULL,
    az DOUBLE PRECISION NOT NULL,
    bx DOUBLE PRECISION NOT NULL,
    by DOUBLE PRECISION NOT NULL,
    bz DOUBLE PRECISION NOT NULL,
    PRIMARY KEY (map_id, span_order),
    FOREIGN KEY (map_id, owner_id) REFERENCES source_identity,
    FOREIGN KEY (map_id, first_ordinal) REFERENCES source_revision,
    FOREIGN KEY (map_id, end_ordinal) REFERENCES source_revision
);
CREATE INDEX source_shape_span_owner ON source_shape_span (map_id, owner_id, end_ordinal);
CREATE TABLE source_shape_cell_current (
    map_id UUID NOT NULL,
    kind VARCHAR(16) NOT NULL,
    tile_level INT NOT NULL,
    cell_x BIGINT NOT NULL,
    cell_y BIGINT NOT NULL,
    cell_z BIGINT NOT NULL,
    span_order BIGINT NOT NULL,
    PRIMARY KEY (map_id, kind, tile_level, cell_x, cell_y, cell_z, span_order),
    FOREIGN KEY (map_id, span_order) REFERENCES source_shape_span
);
CREATE INDEX source_shape_cell_current_span ON source_shape_cell_current (map_id, span_order);
CREATE TABLE source_shape_cell_history (
    map_id UUID NOT NULL,
    kind VARCHAR(16) NOT NULL,
    tile_level INT NOT NULL,
    cell_x BIGINT NOT NULL,
    cell_y BIGINT NOT NULL,
    cell_z BIGINT NOT NULL,
    span_order BIGINT NOT NULL,
    PRIMARY KEY (map_id, kind, tile_level, cell_x, cell_y, cell_z, span_order),
    FOREIGN KEY (map_id, span_order) REFERENCES source_shape_span
);
