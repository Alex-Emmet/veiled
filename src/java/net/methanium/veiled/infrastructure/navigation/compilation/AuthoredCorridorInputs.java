package net.methanium.veiled.infrastructure.navigation.compilation;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationMovementProfile;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathNetwork.Point;
import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.map.persistence.AuthoredNavigation.Control;
import net.methanium.veiled.map.persistence.AuthoredNavigation.ControlRole;
import net.methanium.veiled.map.persistence.AuthoredNavigation.Corridor;
import net.methanium.veiled.map.persistence.AuthoredNavigation.Direction;
import net.methanium.veiled.map.persistence.AuthoredNavigation.Gate;
import net.methanium.veiled.map.persistence.AuthoredNavigation.Owner;
import net.methanium.veiled.map.persistence.AuthoredNavigation.OwnerKind;
import net.methanium.veiled.map.persistence.PathSourceRepository.Allowance;
import net.methanium.veiled.map.persistence.PathSourceRepository.Approach;
import net.methanium.veiled.map.persistence.PathSourceRepository.Configuration;
import net.methanium.veiled.map.persistence.PathSourceRepository.ControlCursor;
import net.methanium.veiled.map.persistence.PathSourceRepository.Destination;
import net.methanium.veiled.map.persistence.PathSourceRepository.Kind;
import net.methanium.veiled.map.persistence.PathSourceRepository.View;
import net.minecraft.world.phys.Vec3;

public final class AuthoredCorridorInputs {
    private static final Allowance PROBE = new Allowance(2, 4096, 32);
    private static final Allowance CONTROL_PAGE = new Allowance(8, 4096, 32);

    private AuthoredCorridorInputs() {}

    static Optional<LinearAuthoredCorridor.Request> link(View source, PathLink link, Direction direction,
            Point from, Point to, NavigationMovementProfile profile) {
        boolean forward = direction == Direction.FORWARD;
        if (source.routingPolicy().permitsPhysicalFallback()
                || !forward && link.direction() != PathLink.Direction.BOTH
                || !from.id().equals(forward ? link.fromId() : link.toId())
                || !to.id().equals(forward ? link.toId() : link.fromId())) return Optional.empty();

        var corridor = corridor(source, new Owner(OwnerKind.LINK, link.id()));
        var entry = gate(source, from.id());
        var arrival = gate(source, to.id());
        if (corridor == null || entry == null || arrival == null) return Optional.empty();

        var controls = controls(source, corridor, LinearAuthoredCorridor.MAX_GATES);
        if (controls == null || controls.stream().anyMatch(control -> control.role() != ControlRole.WAYPOINT))
            return Optional.empty();

        var waypoints = waypoints(forward ? controls : controls.reversed());
        var cell = new LinearAuthoredCorridor(corridor, direction, from.position(), waypoints, to.position(), profile);
        return Optional.of(new LinearAuthoredCorridor.Request(cell, entry,
            new LinearAuthoredCorridor.PointGoal(to.binding(), to.position(), arrival)));
    }

    static Optional<LinearAuthoredCorridor.Request> approach(View source, Approach approach, Destination destination,
            Point from, NavigationMovementProfile profile) {
        if (source.routingPolicy().permitsPhysicalFallback() || !approach.pointId().equals(from.id())
                || !approach.destinationId().equals(destination.id())
                || source.policy(destination.id()).filter(policy -> policy.configuration() == Configuration.EXPLICIT).isEmpty()) {
            return Optional.empty();
        }

        var corridor = corridor(source, new Owner(OwnerKind.APPROACH, approach.id()));
        var entry = gate(source, from.id());
        if (corridor == null || entry == null) return Optional.empty();

        var controls = controls(source, corridor, LinearAuthoredCorridor.MAX_GATES + 1);
        if (controls == null || controls.isEmpty()) return Optional.empty();
        var anchor = controls.removeLast();
        if (anchor.role() != ControlRole.TERMINAL_ANCHOR
                || controls.stream().anyMatch(control -> control.role() != ControlRole.WAYPOINT)) return Optional.empty();

        var target = destination.target().target();
        var end = anchor.position();
        if (!target.contains(end.x(), end.y(), end.z())) return Optional.empty();

        var cell = new LinearAuthoredCorridor(corridor, Direction.FORWARD, from.position(), waypoints(controls),
            new Vec3(end.x(), end.y(), end.z()), profile);
        return Optional.of(new LinearAuthoredCorridor.Request(cell, entry, new LinearAuthoredCorridor.RegionGoal(target)));
    }

    private static List<Control> controls(View source, Corridor corridor, int limit) {
        var cursor = ControlCursor.start(source.revision(), corridor.id());
        var controls = new ArrayList<Control>();
        long sequence = -1;
        for (int read = 0; read <= limit; read++) {
            var page = source.orderedControls(cursor, CONTROL_PAGE);
            var next = page.cursor();
            if (!next.revision().equals(cursor.revision()) || !next.corridorId().equals(corridor.id())) return null;
            for (var control : page.values()) {
                if (controls.size() == limit || !control.corridorId().equals(corridor.id()) || control.sequence() <= sequence)
                    return null;
                controls.add(control);
                sequence = control.sequence();
            }
            if (page.exhausted()) return controls;
            if (next.sequence() < cursor.sequence()
                    || next.sequence() == cursor.sequence() && next.identityOrder() <= cursor.identityOrder()) return null;
            cursor = next;
        }
        return null;
    }

    private static List<LinearAuthoredCorridor.Waypoint> waypoints(List<Control> controls) {
        return controls.stream().map(control -> {
            var position = control.position();
            return new LinearAuthoredCorridor.Waypoint(control.id(), new Vec3(position.x(), position.y(), position.z()));
        }).toList();
    }

    private static Corridor corridor(View source, Owner owner) {
        var page = source.authored(Kind.CORRIDOR, owner.id(), -1, PROBE);
        if (!page.revision().equals(source.revision()) || !page.exhausted() || page.values().size() != 1
                || !(page.values().getFirst() instanceof Corridor corridor)
                || !corridor.owner().equals(owner)) return null;

        return corridor;
    }

    public static Gate gate(View source, UUID pointId) {
        var page = source.authored(Kind.GATE, pointId, -1, PROBE);
        if (!page.revision().equals(source.revision()) || !page.exhausted() || page.values().size() != 1
                || !(page.values().getFirst() instanceof Gate gate)
                || !gate.pointId().equals(pointId)) return null;

        return gate;
    }
}
