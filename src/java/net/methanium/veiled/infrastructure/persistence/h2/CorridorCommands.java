package net.methanium.veiled.infrastructure.persistence.h2;

import static net.methanium.veiled.infrastructure.persistence.h2.SourceEdits.*;
import static net.methanium.veiled.map.persistence.PathSourceRepository.*;

import java.io.DataOutputStream;
import java.io.IOException;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.map.authoring.PathCorridorEdit;
import net.methanium.veiled.map.authoring.PathCorridorEdit.Connect;
import net.methanium.veiled.map.authoring.PathCorridorEdit.Split;
import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.map.navigation.PathPoint;
import net.methanium.veiled.map.persistence.AuthoredNavigation.*;

final class CorridorCommands {
    private CorridorCommands() {}

    static List<Change> prepare(PathCorridorEdit edit, int allowance) {
        if (!(edit instanceof Connect connect)) return List.of();
        if (2L + connect.controls().size() + connect.entries().size() > allowance) throw new EditAllowanceExceeded();

        var link = new PathLink(connect.linkId(), connect.from(), connect.to(), connect.direction());
        var corridor = new Corridor(connect.corridorId(), new Owner(OwnerKind.LINK, link.id()), connect.envelope(), connect.traversals());
        boolean reversed = !link.fromId().equals(connect.from());
        var controls = connect.controls().stream().sorted(Comparator.comparingLong(Control::sequence)).toList();
        var rows = new ArrayList<Change>();
        rows.add(new Put(new Link(link)));
        rows.add(new Put(corridor));
        long previous = -1;
        for (var control : controls) {
            if (control.sequence() == previous || !control.corridorId().equals(corridor.id())) {
                throw new IllegalArgumentException("Invalid control order or owner");
            }
            previous = control.sequence();
        }
        appendControls(rows, corridor.id(), reversed ? controls.reversed() : controls);
        for (var entry : connect.entries()) {
            if (!entry.corridorId().equals(corridor.id())) throw new IllegalArgumentException("Wrong corridor entry owner");
            rows.add(new Put(reversed ? entry.reversed() : entry));
        }
        rows.sort(Comparator.comparing(Change::kind).thenComparing(Change::id));
        return rows;
    }

    static void fingerprint(DataOutputStream bytes, PathCorridorEdit edit, List<Change> changes) throws IOException {
        switch (edit) {
            case Connect ignored -> {
                bytes.writeUTF("connect");
                bytes.writeInt(changes.size());
            }
            case Split split -> {
                bytes.writeUTF("split");
                uuid(bytes, split.corridorId());
                uuid(bytes, split.cut().before());
                uuid(bytes, split.cut().after());
                bytes.writeDouble(split.cut().fraction());
                uuid(bytes, split.firstLink());
                uuid(bytes, split.secondLink());
                uuid(bytes, split.firstCorridor());
                uuid(bytes, split.secondCorridor());
                fingerprintChange(bytes, new Put(split.gate()));
            }
        }
    }

    static List<Change> resolve(Connection connection, UUID map, PathCorridorEdit edit, List<Change> prepared, int allowance)
            throws SQLException, InvalidEdit {
        return switch (edit) {
            case Connect ignored -> {
                for (var row : prepared) PathCommands.requireNew(connection, map, row.id());
                yield prepared;
            }
            case Split split -> split(connection, map, split, allowance);
        };
    }

    private static List<Change> split(Connection connection, UUID map, Split edit, int allowance)
            throws SQLException, InvalidEdit {
        if (!(value(connection, map, SourceTable.CORRIDOR, edit.corridorId()) instanceof Corridor original)
                || original.owner().kind() != OwnerKind.LINK
                || !(value(connection, map, SourceTable.LINK, original.owner().id()) instanceof Link(var link))) {
            throw new InvalidEdit();
        }
        var pointId = edit.gate().pointId();
        var fresh = List.of(pointId, edit.gate().id(), edit.firstLink(), edit.secondLink(), edit.firstCorridor(), edit.secondCorridor());
        for (UUID id : fresh) PathCommands.requireNew(connection, map, id);
        int fixed = fresh.size() + 2;
        if (allowance < fixed) throw new EditAllowanceExceeded();
        var controls = Jdbc.rows(connection, "SELECT * FROM " + SourceTable.CONTROL.current
            + " WHERE map_id = ? AND corridor_id = ? ORDER BY sequence_key FETCH FIRST ? ROWS ONLY",
            row -> (Control) SourceTable.CONTROL.decode(row), map, original.id(), (long) allowance - fixed + 1);
        if (controls.size() > allowance - fixed) throw new EditAllowanceExceeded();

        var anchors = new ArrayList<Anchor>();
        anchors.add(point(connection, map, link.fromId()));
        for (var control : controls) anchors.add(new Anchor(control.id(), control.position()));
        anchors.add(point(connection, map, link.toId()));

        var order = new HashMap<UUID, Integer>();
        for (int i = 0; i < anchors.size(); i++) order.put(anchors.get(i).id(), i);
        int section = section(order, anchors, edit.cut());
        double cut = edit.cut().fraction();
        int pivot = cut == 0 ? section : cut == 1 ? section + 1 : -1;
        if (pivot == 0 || pivot == anchors.size() - 1) throw new InvalidEdit();

        var a = anchors.get(section).position();
        var b = anchors.get(section + 1).position();
        var position = pivot >= 0 ? anchors.get(pivot).position()
            : new Position(interpolate(a.x(), b.x(), cut), interpolate(a.y(), b.y(), cut), interpolate(a.z(), b.z(), cut));
        var firstLink = new PathLink(edit.firstLink(), link.fromId(), pointId, link.direction());
        var secondLink = new PathLink(edit.secondLink(), pointId, link.toId(), link.direction());
        boolean reverseFirst = !firstLink.fromId().equals(link.fromId());
        boolean reverseSecond = !secondLink.fromId().equals(pointId);
        var firstControls = controls.subList(0, pivot >= 0 ? pivot - 1 : section);
        var secondControls = controls.subList(pivot >= 0 ? pivot : section, controls.size());
        var rows = new ArrayList<Change>();
        rows.add(new Delete(Kind.LINK, link.id()));
        rows.add(new Delete(Kind.CORRIDOR, original.id()));
        rows.add(new Put(new Point(new PathPoint(pointId, position.x(), position.y(), position.z()))));
        rows.add(new Put(edit.gate()));
        rows.add(new Put(new Link(firstLink)));
        rows.add(new Put(new Link(secondLink)));
        rows.add(new Put(new Corridor(edit.firstCorridor(), new Owner(OwnerKind.LINK, firstLink.id()),
            original.envelope(), original.traversals())));
        rows.add(new Put(new Corridor(edit.secondCorridor(), new Owner(OwnerKind.LINK, secondLink.id()),
            original.envelope(), original.traversals())));
        if (pivot >= 0) rows.add(new Delete(Kind.CONTROL, anchors.get(pivot).id()));
        appendControls(rows, edit.firstCorridor(), reverseFirst ? firstControls.reversed() : firstControls);
        appendControls(rows, edit.secondCorridor(), reverseSecond ? secondControls.reversed() : secondControls);

        var entries = Jdbc.rows(connection, "SELECT * FROM " + SourceTable.ENTRY_BINDING.current
            + " WHERE map_id = ? AND corridor_id = ? ORDER BY identity_order FETCH FIRST ? ROWS ONLY",
            row -> (EntryBinding) SourceTable.ENTRY_BINDING.decode(row), map, original.id(), (long) allowance - rows.size() + 1);
        if (entries.size() > allowance - rows.size()) throw new EditAllowanceExceeded();
        for (var binding : entries) {
            int from = section(order, anchors, binding.first());
            int to = section(order, anchors, binding.last());
            boolean first = before(from, binding.first().fraction(), section, cut)
                && before(to, binding.last().fraction(), section, cut);
            boolean second = before(section, cut, from, binding.first().fraction())
                && before(section, cut, to, binding.last().fraction());
            if (!first && !second) throw new InvalidEdit();
            var firstLocation = remap(binding.first(), from, section, cut, first, pointId, anchors);
            var lastLocation = remap(binding.last(), to, section, cut, first, pointId, anchors);
            var remapped = new EntryBinding(binding.id(), binding.entryRegionId(),
                first ? edit.firstCorridor() : edit.secondCorridor(), binding.direction(), firstLocation, lastLocation);
            rows.add(new Put((first ? reverseFirst : reverseSecond) ? remapped.reversed() : remapped));
        }
        return rows;
    }

    private static boolean before(int index, double fraction, int other, double otherFraction) {
        if (fraction == 1) {
            index++;
            fraction = 0;
        }
        if (otherFraction == 1) {
            other++;
            otherFraction = 0;
        }
        return index < other || index == other && fraction <= otherFraction;
    }

    private static ShapeLocation remap(ShapeLocation location, int index, int section, double cut, boolean first,
            UUID point, List<Anchor> anchors) {
        if (first) {
            if (index == section && cut > 0) return new ShapeLocation(location.before(), point, location.fraction() / cut);
            if (index == section && cut == 0) return new ShapeLocation(anchors.get(section - 1).id(), point, 1);
            if (index == section + 1 && cut == 1) return new ShapeLocation(anchors.get(section).id(), point, 1);
            if (index == section - 1 && cut == 0) return new ShapeLocation(location.before(), point, location.fraction());
        } else {
            if (index == section && cut < 1) return new ShapeLocation(point, location.after(), (location.fraction() - cut) / (1 - cut));
            if (index == section && cut == 1) return new ShapeLocation(point, anchors.get(section + 2).id(), 0);
            if (index == section - 1 && cut == 0) return new ShapeLocation(point, anchors.get(section + 1).id(), 0);
            if (index == section + 1 && cut == 1) return new ShapeLocation(point, location.after(), location.fraction());
        }
        return location;
    }

    private static int section(HashMap<UUID, Integer> order, List<Anchor> anchors, ShapeLocation location) throws InvalidEdit {
        var index = order.get(location.before());
        if (index == null || index == anchors.size() - 1 || !anchors.get(index + 1).id().equals(location.after())) {
            throw new InvalidEdit();
        }
        return index;
    }

    private static Anchor point(Connection connection, UUID map, UUID id) throws SQLException, InvalidEdit {
        if (!(value(connection, map, SourceTable.POINT, id) instanceof Point(var point))) throw new InvalidEdit();
        return new Anchor(id, new Position(point.x(), point.y(), point.z()));
    }

    private static Value value(Connection connection, UUID map, SourceTable table, UUID id) throws SQLException {
        return SourceView.value(connection, table, map, id, null);
    }

    private static double interpolate(double from, double to, double fraction) {
        return Math.fma(fraction, to - from, from);
    }

    private static void appendControls(List<Change> rows, UUID corridor, List<Control> controls) {
        for (int i = 0; i < controls.size(); i++) {
            var control = controls.get(i);
            rows.add(new Put(new Control(control.id(), corridor, i, control.position(), control.role())));
        }
    }
}
