package net.methanium.veiled.infrastructure.persistence.h2;

import static net.methanium.veiled.map.persistence.PathSourceRepository.*;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import net.methanium.veiled.map.model.position.PositionAnchor;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.model.position.PositionTarget;
import net.methanium.veiled.map.navigation.NavigationRoutingPolicy;
import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.map.persistence.AuthoredNavigation;
import net.methanium.veiled.map.persistence.AuthoredNavigation.*;
import net.methanium.veiled.map.navigation.PathPoint;
import net.methanium.veiled.map.spatial.NamedLocation;
import net.methanium.veiled.map.spatial.SpatialMetadata;

enum SourceTable {
    POINT("x DOUBLE PRECISION,y DOUBLE PRECISION,z DOUBLE PRECISION,cell_x BIGINT,cell_y BIGINT,cell_z BIGINT"),
    LINK("from_id UUID,to_id UUID,direction VARCHAR(8),first_id UUID,second_id UUID,preference VARCHAR(16)",
        "FOREIGN KEY (map_id, from_id) REFERENCES source_identity",
        "FOREIGN KEY (map_id, to_id) REFERENCES source_identity"),
    DESTINATION("destination_kind VARCHAR(16),x_bits BIGINT,y_bits BIGINT,z_bits BIGINT,yaw_bits INT,pitch_bits INT,"
        + "radius DOUBLE PRECISION,tolerance DOUBLE PRECISION,location_id VARCHAR(" + SpatialMetadata.MAX_ID_LENGTH
        + "),label_key VARCHAR(" + NamedLocation.MAX_LABEL_LENGTH + ")"),
    APPROACH("destination_id UUID,point_id UUID",
        "FOREIGN KEY (map_id, destination_id) REFERENCES source_identity",
        "FOREIGN KEY (map_id, point_id) REFERENCES source_identity"),
    POLICY("configuration VARCHAR(16)"),
    ROUTING("routing_policy VARCHAR(24),semantic_format INT"),
    CORRIDOR("owner_kind VARCHAR(8),owner_id UUID,half_width DOUBLE PRECISION,below_feet DOUBLE PRECISION,"
        + "above_feet DOUBLE PRECISION,traversals INT", reference("owner_id")),
    CONTROL("corridor_id UUID,sequence_key BIGINT,x DOUBLE PRECISION,y DOUBLE PRECISION,z DOUBLE PRECISION,"
        + "control_role VARCHAR(16)", reference("corridor_id")),
    GATE("point_id UUID,horizontal DOUBLE PRECISION,vertical DOUBLE PRECISION", reference("point_id")),
    ENTRY_REGION("min_x DOUBLE PRECISION,min_y DOUBLE PRECISION,min_z DOUBLE PRECISION,"
        + "max_x DOUBLE PRECISION,max_y DOUBLE PRECISION,max_z DOUBLE PRECISION"),
    ENTRY_BINDING("entry_id UUID,corridor_id UUID,travel_direction VARCHAR(8),first_before UUID,first_after UUID,"
        + "first_fraction DOUBLE PRECISION,last_before UUID,last_after UUID,last_fraction DOUBLE PRECISION",
        reference("entry_id"), reference("corridor_id"), reference("first_before"), reference("first_after"),
        reference("last_before"), reference("last_after")),
    ORIGIN_DOMAIN("domain_tag VARCHAR(16)"),
    ORIGIN_MEMBER("domain_id UUID,origin_kind VARCHAR(16),origin_id UUID", reference("domain_id"), reference("origin_id")),
    REQUIRED_ROUTE("domain_id UUID,destination_id UUID,baseline_digest VARCHAR(64)",
        reference("domain_id"), reference("destination_id"));

    static final List<SourceTable> V1 = List.of(POINT, LINK, DESTINATION, APPROACH, POLICY);

    private static String reference(String column) {
        return "FOREIGN KEY (map_id, " + column + ") REFERENCES source_identity";
    }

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
            case "ENTRY_BINDING" -> 512;
            case "CORRIDOR", "CONTROL", "ENTRY_REGION", "REQUIRED_ROUTE" -> 256;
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
            case ROUTING -> ", CHECK (object_id = map_id)";
            case CORRIDOR -> ", UNIQUE (map_id, owner_kind, owner_id)";
            case CONTROL -> ", UNIQUE (map_id, corridor_id, sequence_key)";
            case GATE -> ", UNIQUE (map_id, point_id)";
            case ORIGIN_MEMBER -> ", UNIQUE (map_id, domain_id, origin_kind, origin_id)";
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
            case CONTROL -> statements.add("CREATE INDEX source_control_sequence ON " + current
                + " (map_id, corridor_id, sequence_key, identity_order)");
            default -> {}
        }
        for (String column : owners()) {
            statements.add("CREATE INDEX " + current + "_" + column + " ON " + current
                + " (map_id, " + column + ", identity_order)");
        }
        return statements;
    }

    List<String> owners() {
        return switch (this) {
            case CORRIDOR -> List.of("owner_id");
            case CONTROL -> List.of("corridor_id");
            case GATE -> List.of("point_id");
            case ENTRY_BINDING -> List.of("entry_id", "corridor_id");
            case ORIGIN_MEMBER -> List.of("domain_id", "origin_id");
            case REQUIRED_ROUTE -> List.of("domain_id", "destination_id");
            default -> List.of();
        };
    }

    List<UUID> ownerIds(AuthoredNavigation.Row value) {
        return switch (value) {
            case Corridor row -> List.of(row.owner().id());
            case Control row -> List.of(row.corridorId());
            case Gate row -> List.of(row.pointId());
            case EntryBinding row -> List.of(row.entryRegionId(), row.corridorId());
            case OriginMember row -> List.of(row.domainId(), row.originId());
            case RequiredRoute row -> List.of(row.domainId(), row.destinationId());
            default -> List.of();
        };
    }

    static Object[] fields(Value value) {
        return switch (value) {
            case Point(var point) -> {
                var cell = Cell.containing(point);
                yield new Object[]{point.x(), point.y(), point.z(), cell.x(), cell.y(), cell.z()};
            }
            case Link(var link) -> {
                boolean ordered = link.fromId().compareTo(link.toId()) < 0;
                var first = ordered ? link.fromId() : link.toId();
                var second = ordered ? link.toId() : link.fromId();
                // Normal links use the column default, so they match earlier schemas and edit fingerprints.
                yield link.preference() == PathLink.Preference.NORMAL
                    ? new Object[]{link.fromId(), link.toId(), link.direction().name(), first, second}
                    : new Object[]{link.fromId(), link.toId(), link.direction().name(), first, second, link.preference().name()};
            }
            case Destination(var id, var kind, var target, var presentation) -> new Object[]{kind.name(),
                Double.doubleToLongBits(target.x()), Double.doubleToLongBits(target.y()), Double.doubleToLongBits(target.z()),
                Float.floatToIntBits(target.yaw()), Float.floatToIntBits(target.pitch()),
                target.radius(), target.target().verticalTolerance(),
                presentation.map(LocationPresentation::id).orElse(""),
                presentation.map(LocationPresentation::labelKey).orElse("")};
            case Approach(var id, var destination, var point) -> new Object[]{destination, point};
            case Policy(var id, var configuration) -> new Object[]{configuration.name()};
            case RoutingSettings row -> new Object[]{row.policy().name(), row.semanticFormat()};
            case Corridor row -> new Object[]{row.owner().kind().name(), row.owner().id(), row.envelope().halfWidth(),
                row.envelope().belowFeet(), row.envelope().aboveFeet(), traversalBits(row.traversals())};
            case Control row -> new Object[]{row.corridorId(), row.sequence(), row.position().x(), row.position().y(),
                row.position().z(), row.role().name()};
            case Gate row -> new Object[]{row.pointId(), row.horizontal(), row.vertical()};
            case EntryRegion row -> new Object[]{row.min().x(), row.min().y(), row.min().z(),
                row.max().x(), row.max().y(), row.max().z()};
            case EntryBinding row -> new Object[]{row.entryRegionId(), row.corridorId(), row.direction().name(),
                row.first().before(), row.first().after(), row.first().fraction(),
                row.last().before(), row.last().after(), row.last().fraction()};
            case OriginDomain row -> new Object[]{"ORIGIN_DOMAIN"};
            case OriginMember row -> new Object[]{row.domainId(), row.originKind().name(), row.originId()};
            case RequiredRoute row -> new Object[]{row.domainId(), row.destinationId(), row.baselineAccessDigest()};
        };
    }

    Value decode(ResultSet row) throws SQLException {
        var id = row.getObject("object_id", UUID.class);
        return switch (this) {
            case POINT -> new Point(new PathPoint(id, row.getDouble("x"), row.getDouble("y"), row.getDouble("z")));
            case LINK -> new Link(new PathLink(id, row.getObject("from_id", UUID.class), row.getObject("to_id", UUID.class),
                PathLink.Direction.valueOf(row.getString("direction")), preference(row)));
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
            case ROUTING -> new RoutingSettings(id, NavigationRoutingPolicy.valueOf(row.getString("routing_policy")),
                row.getInt("semantic_format"));
            case CORRIDOR -> new Corridor(id, new Owner(OwnerKind.valueOf(row.getString("owner_kind")), id(row, "owner_id")),
                new Envelope(row.getDouble("half_width"), row.getDouble("below_feet"), row.getDouble("above_feet")),
                traversals(row.getInt("traversals")));
            case CONTROL -> new Control(id, id(row, "corridor_id"), row.getLong("sequence_key"),
                new Position(row.getDouble("x"), row.getDouble("y"), row.getDouble("z")),
                ControlRole.valueOf(row.getString("control_role")));
            case GATE -> new Gate(id, id(row, "point_id"), row.getDouble("horizontal"), row.getDouble("vertical"));
            case ENTRY_REGION -> new EntryRegion(id,
                new Position(row.getDouble("min_x"), row.getDouble("min_y"), row.getDouble("min_z")),
                new Position(row.getDouble("max_x"), row.getDouble("max_y"), row.getDouble("max_z")));
            case ENTRY_BINDING -> new EntryBinding(id, id(row, "entry_id"), id(row, "corridor_id"),
                Direction.valueOf(row.getString("travel_direction")), location(row, "first"), location(row, "last"));
            case ORIGIN_DOMAIN -> new OriginDomain(id);
            case ORIGIN_MEMBER -> new OriginMember(id, id(row, "domain_id"), OriginKind.valueOf(row.getString("origin_kind")),
                id(row, "origin_id"));
            case REQUIRED_ROUTE -> new RequiredRoute(id, id(row, "domain_id"), id(row, "destination_id"),
                row.getString("baseline_digest"));
        };
    }

    private static PathLink.Preference preference(ResultSet row) throws SQLException {
        var columns = row.getMetaData();
        for (int i = columns.getColumnCount(); i > 0; i--) {
            if (columns.getColumnLabel(i).equalsIgnoreCase("preference"))
                return PathLink.Preference.valueOf(row.getString(i));
        }
        return PathLink.Preference.NORMAL;
    }

    private static UUID id(ResultSet row, String column) throws SQLException {
        return row.getObject(column, UUID.class);
    }

    private static ShapeLocation location(ResultSet row, String prefix) throws SQLException {
        return new ShapeLocation(id(row, prefix + "_before"), id(row, prefix + "_after"), row.getDouble(prefix + "_fraction"));
    }

    private static int traversalTag(Traversal traversal) {
        return switch (traversal) {
            case WALK -> 1;
            case JUMP -> 2;
            case CLIMB -> 4;
        };
    }

    private static int traversalBits(java.util.Set<Traversal> values) {
        int bits = 0;
        for (var value : values) bits |= traversalTag(value);
        return bits;
    }

    private static EnumSet<Traversal> traversals(int bits) throws SQLException {
        if (bits < 1 || bits > 7) throw new SQLException("Invalid source traversal flags");
        var values = EnumSet.noneOf(Traversal.class);
        for (var value : Traversal.values()) {
            if ((bits & traversalTag(value)) != 0) values.add(value);
        }
        return values;
    }

    void append(Connection connection, UUID map, UUID id, long order, long ordinal, Value value) throws SQLException {
        var fields = value == null ? new Object[0] : fields(value);
        var parameters = new Object[4 + fields.length];
        parameters[0] = map;
        parameters[1] = id;
        parameters[2] = order;
        parameters[3] = ordinal;
        System.arraycopy(fields, 0, parameters, 4, fields.length);

        String placeholders = "?, ".repeat(parameters.length);
        String columnNames = Arrays.stream(columns, 0, fields.length).map(column -> ", " + column.split(" ", 2)[0])
            .collect(Collectors.joining());
        String keys = " (map_id, object_id, identity_order, ordinal" + columnNames;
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
