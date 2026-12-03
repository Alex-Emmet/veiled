package net.methanium.veiled.infrastructure.navigation.path;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationNode;
import net.methanium.veiled.infrastructure.navigation.page.NavigationGraphAccess;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPage;
import net.methanium.veiled.infrastructure.navigation.page.PhysicalArcRef;
import net.methanium.veiled.infrastructure.navigation.page.ShardedNavigationPage;
import net.methanium.veiled.infrastructure.navigation.storage.InvalidNavigationArtifactException;

record GuidedPhysicalArc(NavigationNode source, NavigationNode target, NavigationPage.Arc geometry,
        List<Integer> endMicrosegments) {
    static GuidedPhysicalArc resolve(NavigationGraphAccess.Sharded graph, CompiledPathPiece display,
            RoadIndex.CorridorWitness witness, Runnable checkpoint) throws IOException {
        var resolved = resolve(graph, witness.physical(), checkpoint);
        var arc = resolved.geometry();
        if (!resolved.source().position().equals(display.from()) || arc.traversal() != display.traversal()
                || arc.cost() != display.cost() || !arc.passage().equals(display.passage())
                || !arc.portals().stream().distinct().sorted().toList().equals(display.portals()))
            throw invalid("Guidance geometry differs from its certified physical arc");
        if (witness.transition().crossings().stream().anyMatch(crossing -> crossing.segment() >= arc.motion().ends().size()))
            throw invalid("Corridor crossing lies outside its certified motion");
        return resolved;
    }

    static GuidedPhysicalArc resolve(NavigationGraphAccess.Sharded graph, PhysicalArcRef physical, Runnable checkpoint)
            throws IOException {
        var source = graph.requireNode(physical.from(), checkpoint);
        long ordinal = physical.outgoingOrdinal();
        if (ordinal >= source.outgoing()) throw invalid("Guidance physical arc ordinal exceeds node degree");
        var key = ShardedNavigationPage.Key.adjacency(physical.from(), ShardedNavigationPage.Kind.OUTGOING, ordinal);
        NavigationPage.Arc arc;
        try (var lease = graph.require(key, checkpoint)) {
            var arcs = lease.outgoing(physical.from(), key.firstOrdinal());
            if (arcs.size() != Math.min(source.outgoing() - key.firstOrdinal(), ShardedNavigationPage.ADJACENCY_PER_PAGE))
                throw invalid("Incomplete guidance physical adjacency");
            arc = arcs.get(Math.toIntExact(ordinal - key.firstOrdinal()));
        }
        var target = graph.requireNode(arc.target(), checkpoint).geometry();
        try {
            arc.validateEndpoints(source.geometry(), target);
        } catch (IllegalArgumentException failure) {
            throw new InvalidNavigationArtifactException("Invalid guidance physical arc endpoints", failure);
        }
        var motion = arc.motion();
        if (motion == null || !motion.profile().id().equals(graph.identity().movementProfile()))
            throw invalid("Guidance physical arc lacks certified motion");
        var ends = motion.ends();

        var ranges = new ArrayList<Integer>(arc.passage().size());
        int next = 0;
        for (var point : arc.passage()) {
            while (next < ends.size() && !ends.get(next).equals(point)) next++;
            if (next == ends.size()) throw invalid("Display endpoint lacks a certified motion endpoint");
            ranges.add(++next);
        }
        if (next != ends.size()) throw invalid("Display leaves certified motion unmapped");
        return new GuidedPhysicalArc(source.geometry(), target, arc, List.copyOf(ranges));
    }

    int firstMicrosegment(int segment) {
        return segment == 0 ? 0 : endMicrosegments.get(segment - 1);
    }

    private static InvalidNavigationArtifactException invalid(String reason) {
        return new InvalidNavigationArtifactException(reason);
    }
}
