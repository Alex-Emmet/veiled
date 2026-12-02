package net.methanium.veiled.infrastructure.persistence.h2;

import static net.methanium.veiled.map.persistence.PathSourceRepository.*;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import net.methanium.veiled.map.model.position.PositionAnchor;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.model.position.PositionTarget;
import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.map.navigation.PathPoint;
import net.methanium.veiled.map.spatial.NamedLocation;
import net.methanium.veiled.map.spatial.SpatialMetadata;

enum SourceTable {
    POINT("x DOUBLE PRECISION,y DOUBLE PRECISION,z DOUBLE PRECISION,cell_x BIGINT,cell_y BIGINT,cell_z BIGINT"),
    LINK("from_id UUID,to_id UUID,direction VARCHAR(8),first_id UUID,second_id UUID",
        "FOREIGN KEY (map_id, from_id) REFERENCES source_identity",
        "FOREIGN KEY (map_id, to_id) REFERENCES source_identity"),
    DESTINATION("destination_kind VARCHAR(16),x_bits BIGINT,y_bits BIGINT,z_bits BIGINT,yaw_bits INT,pitch_bits INT,"
        + "radius DOUBLE PRECISION,tolerance DOUBLE PRECISION,location_id VARCHAR(" + SpatialMetadata.MAX_ID_LENGTH
        + "),label_key VARCHAR(" + NamedLocation.MAX_LABEL_LENGTH + ")"),
    APPROACH("destination_id UUID,point_id UUID",
        "FOREIGN KEY (map_id, destination_id) REFERENCES source_identity",
        "FOREIGN KEY (map_id, point_id) REFERENCES source_identity"),
    POLICY("configuration VARCHAR(16)");

    final String current;
    final String history;
    final String predecessor;
    final String versionOrder;
    final long decodedBytes;
    private final String[] columns;
    private final String[] relations;

    SourceTable(String columns, String... relations) {
        this.columns = columns.split(",");
        this.relations = relations;
        this.current = "source_" + name().toLowerCase(Locale.ROOT) + "_current";
        this.history = "source_" + name().toLowerCase(Locale.ROOT) + "_version";
        this.predecessor = history + "_predecessor";
        this.versionOrder = history + "_order";
        // Reserve a fixed allowance per detached value, including its IDs and nested records.
        this.decodedBytes = switch (name()) {
            case "DESTINATION" -> 1_024;
            case "LINK", "APPROACH" -> 192;
            default -> 128;
        };
    }

    List<String> schema() {
        String columnsPresent = Arrays.stream(columns).map(column -> column + " NOT NULL")
            .collect(Collectors.joining(", "));
        String payloadPresent = Arrays.stream(columns).map(column -> column.split(" ", 2)[0] + " IS NOT NULL")
            .collect(Collectors.joining(" AND "));
        String common = "map_id UUID NOT NULL, object_id UUID NOT NULL, identity_order BIGINT NOT NULL,"
            + " ordinal BIGINT NOT NULL, FOREIGN KEY (map_id, object_id) REFERENCES source_identity,"
            + " FOREIGN KEY (map_id, ordinal) REFERENCES source_revision, ";
        String references = relations.length == 0 ? "" : ", " + String.join(", ", relations);
        String currentChecks = switch (this) {
            case LINK -> ", UNIQUE (map_id, first_id, second_id)";
            case APPROACH -> ", UNIQUE (map_id, destination_id, point_id)";
            default -> "";
        };

        var statements = new java.util.ArrayList<>(List.of(
            "CREATE TABLE " + current + " (" + common + columnsPresent
                + ", PRIMARY KEY (map_id, object_id), UNIQUE (map_id, identity_order)" + references + currentChecks + ")",
            "CREATE TABLE " + history + " (" + common + String.join(", ", columns)
                + ", deleted BOOLEAN NOT NULL, CHECK (deleted OR (" + payloadPresent + "))" + references + ")",
            "CREATE UNIQUE INDEX " + predecessor + " ON " + history + " (map_id, object_id, ordinal DESC)",
            "ALTER TABLE " + history + " ADD CONSTRAINT " + history + "_key "
                + "PRIMARY KEY (map_id, object_id, ordinal DESC) INDEX " + predecessor,
            "CREATE UNIQUE INDEX " + versionOrder + " ON " + history + " (map_id, identity_order, ordinal)"
        ));
        switch (this) {
            case POINT -> statements.add("CREATE INDEX source_point_cell ON " + current
                + " (map_id, cell_x, cell_y, cell_z, identity_order)");
            case APPROACH -> statements.add("CREATE INDEX source_approach_destination ON " + current
                + " (map_id, destination_id, identity_order)");
            default -> {}
        }
        return statements;
    }

    static Object[] fields(Value value) {
        return switch (value) {
            case Point(var point) -> {
                var cell = Cell.containing(point);
                yield new Object[]{point.x(), point.y(), point.z(), cell.x(), cell.y(), cell.z()};
            }
            case Link(var link) -> {
                boolean ordered = link.fromId().compareTo(link.toId()) < 0;
                yield new Object[]{link.fromId(), link.toId(), link.direction().name(),
                    ordered ? link.fromId() : link.toId(), ordered ? link.toId() : link.fromId()};
            }
            case Destination(var id, var kind, var target, var presentation) -> new Object[]{kind.name(),
                Double.doubleToLongBits(target.x()), Double.doubleToLongBits(target.y()), Double.doubleToLongBits(target.z()),
                Float.floatToIntBits(target.yaw()), Float.floatToIntBits(target.pitch()),
                target.radius(), target.target().verticalTolerance(),
                presentation.map(LocationPresentation::id).orElse(""),
                presentation.map(LocationPresentation::labelKey).orElse("")};
            case Approach(var id, var destination, var point) -> new Object[]{destination, point};
            case Policy(var id, var configuration) -> new Object[]{configuration.name()};
        };
    }

    Value decode(ResultSet row) throws SQLException {
        var id = row.getObject("object_id", UUID.class);
        return switch (this) {
            case POINT -> new Point(new PathPoint(id, row.getDouble("x"), row.getDouble("y"), row.getDouble("z")));
            case LINK -> new Link(new PathLink(id, row.getObject("from_id", UUID.class), row.getObject("to_id", UUID.class),
                PathLink.Direction.valueOf(row.getString("direction"))));
            case DESTINATION -> {
                var kind = DestinationKind.valueOf(row.getString("destination_kind"));
                var presentation = kind == DestinationKind.LOCATION
                    ? Optional.of(new LocationPresentation(row.getString("location_id"), row.getString("label_key")))
                    : Optional.<LocationPresentation>empty();
                var anchor = new PositionAnchor(
                    Double.longBitsToDouble(row.getLong("x_bits")), Double.longBitsToDouble(row.getLong("y_bits")),
                    Double.longBitsToDouble(row.getLong("z_bits")), Float.intBitsToFloat(row.getInt("yaw_bits")),
                    Float.intBitsToFloat(row.getInt("pitch_bits")));
                var target = new PositionTarget(anchor, row.getDouble("radius"), row.getDouble("tolerance"));
                yield new Destination(id, kind, new PositionRegion(target), presentation);
            }
            case APPROACH -> new Approach(id, row.getObject("destination_id", UUID.class), row.getObject("point_id", UUID.class));
            case POLICY -> new Policy(id, Configuration.valueOf(row.getString("configuration")));
        };
    }

    void append(Connection connection, UUID map, UUID id, long order, long ordinal, Value value) throws SQLException {
        var fields = value == null ? new Object[columns.length] : fields(value);
        var parameters = new Object[4 + fields.length];
        parameters[0] = map;
        parameters[1] = id;
        parameters[2] = order;
        parameters[3] = ordinal;
        System.arraycopy(fields, 0, parameters, 4, fields.length);

        String placeholders = "?, ".repeat(parameters.length);
        String columnNames = Arrays.stream(columns).map(column -> column.split(" ", 2)[0])
            .collect(Collectors.joining(", "));
        String keys = " (map_id, object_id, identity_order, ordinal, " + columnNames;
        Jdbc.update(connection, "INSERT INTO " + history + keys + ", deleted) VALUES (" + placeholders
            + (value == null ? "TRUE)" : "FALSE)"), parameters);
        if (value != null) {
            Jdbc.update(connection, "INSERT INTO " + current + keys + ") VALUES ("
                + placeholders.substring(0, placeholders.length() - 2) + ")", parameters);
        }
    }

    static SourceTable of(Kind kind) { return valueOf(kind.name()); }

    String payloadColumns() { return String.join(", ", columns); }
}
