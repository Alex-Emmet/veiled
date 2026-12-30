package net.methanium.veiled.infrastructure.navigation.direction;

import static net.methanium.veiled.spatial.navigation.NavigationMovementProfile.*;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.methanium.veiled.infrastructure.navigation.direction.WalkField.Spot;
import net.methanium.veiled.infrastructure.navigation.display.DisplayRouteBuilder;
import net.methanium.veiled.spatial.navigation.NavigationRoute;
import net.methanium.veiled.spatial.navigation.TraversalType;
import net.minecraft.world.phys.Vec3;

/**
 * Follows stored directions from one spot, as far as the caller wants to draw.
 *
 * @param spots the spots passed, starting with the first
 * @param traversals how each following spot is reached
 */
public record RouteTrace(List<Spot> spots, List<TraversalType> traversals, End end) {
    public enum End { ARRIVED, FAR_ENOUGH, MISSING_REGION, UNREACHABLE }

    private static final int MAXIMUM_STEPS = 1024;

    public RouteTrace {
        spots = List.copyOf(spots);
        traversals = List.copyOf(traversals);
    }

    public static RouteTrace follow(WalkField field, DirectionMap directions, Spot start, double distance) {
        var spots = new ArrayList<Spot>(List.of(start));
        var traversals = new ArrayList<TraversalType>();
        double travelled = 0;
        while (true) {
            var spot = spots.getLast();
            if (!directions.loaded(spot.region()) || !field.loaded(spot.region())) return new RouteTrace(spots, traversals, End.MISSING_REGION);
            byte direction = directions.at(spot);
            if (direction == DirectionSearch.GOAL) return new RouteTrace(spots, traversals, End.ARRIVED);
            if (direction == DirectionSearch.UNREACHABLE) return new RouteTrace(spots, traversals, End.UNREACHABLE);
            if (travelled >= distance || spots.size() > MAXIMUM_STEPS) return new RouteTrace(spots, traversals, End.FAR_ENOUGH);
            var next = field.follow(spot, direction);
            if (next == null) return new RouteTrace(spots, traversals, End.MISSING_REGION);
            travelled += next.target().position().distanceTo(spot.position());
            spots.add(next.target());
            traversals.add(next.traversal());
        }
    }

    /**
     * Points that straightening must not skip. They keep the line on a road through its bends,
     * and at the door it uses where it enters or leaves a house.
     */
    public Set<Vec3> kept() {
        var kept = new HashSet<Vec3>();
        for (int first = 0; first < spots.size(); ) {
            int end = first + 1;
            while (end < spots.size() && spots.get(end).road() == spots.get(first).road()) end++;
            if (spots.get(first).road() && end - first > 1) {
                kept.add(spots.get(first).position());
                kept.add(spots.get(end - 1).position());
                kept.addAll(DisplayRouteBuilder.turns(new NavigationRoute(spots.subList(first, end).stream().map(Spot::position).toList())));
            }
            first = end;
        }
        for (int index = 1; index < spots.size(); index++) {
            if (spots.get(index).house() == spots.get(index - 1).house()) continue;
            kept.add(spots.get(index - 1).position());
            kept.add(spots.get(index).position());
        }
        return kept;
    }

    /** The points between two positions, ending with the second. */
    public static List<Vec3> passage(Vec3 from, Vec3 to, TraversalType traversal) {
        double rise = to.y - from.y;
        return switch (traversal) {
            case WALK, CLIMB -> Math.abs(rise) < 1e-3 ? List.of(to)
                : List.of(rise > 0 ? new Vec3(from.x, to.y, from.z) : new Vec3(to.x, from.y, to.z), to);
            case JUMP -> {
                double horizontal = to.subtract(from).horizontalDistance();
                if (rise < -WALK_LANDING_WINDOW && horizontal <= WALK_REACH) yield List.of(new Vec3(to.x, from.y, to.z), to);
                double airtime = jumpAirtime(horizontal, rise), launch = jumpLaunch(airtime, rise);
                var arc = new ArrayList<Vec3>();
                for (int step = 1; step < 4; step++) {
                    double time = airtime * step / 4;
                    var point = from.lerp(to, step / 4.0);
                    arc.add(new Vec3(point.x, from.y + launch * time - JUMP_GRAVITY * time * time / 2, point.z));
                }
                arc.add(to);
                yield arc;
            }
        };
    }
}
