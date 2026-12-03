package net.methanium.veiled.infrastructure.persistence.h2;

import static net.methanium.veiled.infrastructure.persistence.h2.SourceEdits.uuid;
import static net.methanium.veiled.map.authoring.MapEditorAction.*;
import static net.methanium.veiled.map.persistence.PathSourceRepository.*;

import java.io.DataOutputStream;
import java.io.IOException;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.map.navigation.PathPoint;
import net.methanium.veiled.map.persistence.LegacySourceReader;

final class PathCommands {
    static void fingerprint(DataOutputStream bytes, PathEdit action) throws IOException {
        switch (action) {
            case CreatePathPoint(var id, var x, var y, var z) -> position(bytes, "create", id, x, y, z);
            case MovePathPoint(var id, var x, var y, var z) -> position(bytes, "move", id, x, y, z);
            case SplitPathLink(var link, var id, var first, var second, var x, var y, var z) -> {
                position(bytes, "split", id, x, y, z);
                uuid(bytes, link);
                uuid(bytes, first);
                uuid(bytes, second);
            }
            case ConnectPathPoints(var link, var from, var to, var direction) -> {
                boolean reverse = direction == PathLink.Direction.BOTH && from.compareTo(to) > 0;
                bytes.writeUTF("connect");
                uuid(bytes, link);
                uuid(bytes, reverse ? to : from);
                uuid(bytes, reverse ? from : to);
                bytes.writeUTF(direction.name());
            }
            case DeletePathPoint(var id) -> {
                bytes.writeUTF("delete-point");
                uuid(bytes, id);
            }
            case DeletePathLink(var id) -> {
                bytes.writeUTF("delete-link");
                uuid(bytes, id);
            }
            case EditPathBinding(var object, var unresolved, var mode, var point) -> {
                bytes.writeUTF("approach");
                bytes.writeBoolean(object != null);
                if (object != null) uuid(bytes, object);
                else bytes.writeUTF(unresolved.digest());
                bytes.writeUTF(mode.name());
                if (point != null) uuid(bytes, point);
            }
        }
    }

    private static void position(DataOutputStream bytes, String type, UUID id, double x, double y, double z) throws IOException {
        bytes.writeUTF(type);
        uuid(bytes, id);
        bytes.writeDouble(x);
        bytes.writeDouble(y);
        bytes.writeDouble(z);
    }

    static List<Change> resolve(Connection tx, UUID map, PathEdit action, int allowance, boolean authoredSchema)
            throws SQLException, SourceEdits.InvalidEdit {
        return switch (action) {
            case CreatePathPoint(var id, var x, var y, var z) -> {
                var point = new Point(new PathPoint(id, x, y, z));
                if (point.equals(current(tx, map, SourceTable.POINT, id))) yield List.of();
                requireNew(tx, map, id);
                yield List.of(new Put(point));
            }
            case ConnectPathPoints(var id, var from, var to, var direction) -> {
                var link = new PathLink(id, from, to, direction);
                var fields = SourceTable.fields(new Link(link));
                var known = Jdbc.one(tx, "SELECT * FROM " + SourceTable.LINK.current
                    + " WHERE map_id = ? AND first_id = ? AND second_id = ?",
                    row -> ((Link) SourceTable.LINK.decode(row)).value(),
                    map, fields[3], fields[4]);
                if (known != null && known.direction() == direction && known.fromId().equals(link.fromId())) yield List.of();
                requireNew(tx, map, id);
                yield List.of(new Put(new Link(link)));
            }
            case MovePathPoint(var id, var x, var y, var z) -> {
                if (current(tx, map, SourceTable.POINT, id) == null) throw new SourceEdits.InvalidEdit();
                yield List.of(new Put(new Point(new PathPoint(id, x, y, z))));
            }
            case DeletePathPoint(var id) -> List.of(new Delete(Kind.POINT, id));
            case DeletePathLink(var id) -> List.of(new Delete(Kind.LINK, id));
            case SplitPathLink(var id, var pointId, var first, var second, var x, var y, var z) -> {
                if (!(current(tx, map, SourceTable.LINK, id) instanceof Link(var original))) throw new SourceEdits.InvalidEdit();
                if (authoredSchema && Jdbc.one(tx, "SELECT object_id FROM " + SourceTable.CORRIDOR.current
                        + " WHERE map_id = ? AND owner_kind = 'LINK' AND owner_id = ?",
                        row -> row.getObject(1, UUID.class), map, id) != null) throw new SourceEdits.InvalidEdit();
                requireNew(tx, map, pointId);
                requireNew(tx, map, first);
                requireNew(tx, map, second);
                yield List.of(new Delete(Kind.LINK, id), new Put(new Point(new PathPoint(pointId, x, y, z))),
                    new Put(new Link(new PathLink(first, original.fromId(), pointId, original.direction()))),
                    new Put(new Link(new PathLink(second, pointId, original.toId(), original.direction()))));
            }
            case EditPathBinding binding -> approaches(tx, map, binding, allowance);
        };
    }

    private static List<Change> approaches(Connection tx, UUID map, EditPathBinding edit, int allowance)
            throws SQLException, SourceEdits.InvalidEdit {
        UUID object = edit.objectId();
        if (object == null || current(tx, map, SourceTable.DESTINATION, object) == null) throw new SourceEdits.InvalidEdit();
        UUID point = edit.pointId();
        if (edit.mode() == EditPathBinding.Mode.ADD || edit.mode() == EditPathBinding.Mode.REPLACE) {
            if (current(tx, map, SourceTable.POINT, point) == null) throw new SourceEdits.InvalidEdit();
        }

        var changes = new ArrayList<Change>();
        switch (edit.mode()) {
            case ADD -> {
                if (approach(tx, map, object, point) == null) changes.add(new Put(new Approach(
                    LegacySourceReader.approachId(object, point), object, point)));
            }
            case REMOVE -> {
                UUID existing = approach(tx, map, object, point);
                if (existing == null) return List.of();
                changes.add(new Delete(Kind.APPROACH, existing));
            }
            case AUTOMATIC, REPLACE -> {
                var rows = Jdbc.rows(tx, "SELECT object_id, point_id FROM " + SourceTable.APPROACH.current
                    + " USE INDEX (source_approach_destination) WHERE map_id = ? AND destination_id = ?"
                    + " ORDER BY map_id, destination_id, identity_order FETCH FIRST ? ROWS ONLY",
                    row -> new Approach(row.getObject(1, UUID.class), object, row.getObject(2, UUID.class)), map, object, (long) allowance + 1);
                if (rows.size() > allowance) throw new EditAllowanceExceeded();
                boolean kept = false;
                for (var existing : rows) {
                    if (existing.pointId().equals(point)) kept = true;
                    else changes.add(new Delete(Kind.APPROACH, existing.id()));
                }
                if (point != null && !kept) changes.add(new Put(new Approach(LegacySourceReader.approachId(object, point), object, point)));
            }
        }
        var configuration = edit.mode() == EditPathBinding.Mode.AUTOMATIC ? Configuration.UNCONFIGURED : Configuration.EXPLICIT;
        changes.add(new Put(new Policy(object, configuration)));
        return changes;
    }

    private static UUID approach(Connection tx, UUID map, UUID object, UUID point) throws SQLException {
        return Jdbc.one(tx, "SELECT object_id FROM " + SourceTable.APPROACH.current
            + " WHERE map_id = ? AND destination_id = ? AND point_id = ?", row -> row.getObject(1, UUID.class), map, object, point);
    }

    private static Value current(Connection tx, UUID map, SourceTable table, UUID id) throws SQLException {
        return SourceView.value(tx, table, map, id, null);
    }

    static void requireNew(Connection tx, UUID map, UUID id) throws SQLException, SourceEdits.InvalidEdit {
        if (Jdbc.one(tx, "SELECT object_id FROM source_identity WHERE map_id = ? AND object_id = ?",
                row -> row.getObject(1, UUID.class), map, id) != null) throw new SourceEdits.InvalidEdit();
    }

    private PathCommands() {}
}
