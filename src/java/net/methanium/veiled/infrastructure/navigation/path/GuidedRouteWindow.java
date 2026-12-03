package net.methanium.veiled.infrastructure.navigation.path;

import java.util.List;
import java.util.Objects;
import net.methanium.veiled.infrastructure.navigation.page.NavigationArtifactIdentity;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.search.RouteWindow;
import net.methanium.veiled.map.model.position.PositionTarget;

public record GuidedRouteWindow(RouteWindow geometry, NavigationArtifactIdentity artifact, long itineraryRevision,
        List<GuidanceSpan> spans, List<NodeGateOccurrence> nodeGates, PassageOrigin terminal, PositionTarget terminalTarget) {
    public GuidedRouteWindow {
        Objects.requireNonNull(geometry);
        Objects.requireNonNull(artifact);
        spans = List.copyOf(spans);
        nodeGates = List.copyOf(nodeGates);
        if (!PagedNavigationFile.nodeGateProofs(artifact.formatVersion()) || itineraryRevision < 0
                || spans.size() != geometry.route().segments().size()
                || geometry.last() != (terminal != null) || (terminal != null) != (terminalTarget != null)
                || terminal != null && terminal.destination() == null
                || spans.isEmpty() && terminal == null)
            throw new IllegalArgumentException("Invalid proven guidance window");
        long from = geometry.startSegment(), end = Math.addExact(from, spans.size());
        if (terminalTarget != null) {
            var pose = geometry.route().waypoints().getLast();
            if (!terminalTarget.contains(pose.x, pose.y, pose.z))
                throw new IllegalArgumentException("Guidance terminal pose lies outside its destination");
        }
        if (from == 0 && !spans.isEmpty()) {
            var first = spans.getFirst();
            if (first.segment() != 0 || first.entry() == null && (first.occurrence() != 0
                    || first.piece() == 0 && first.fromSection() != 0 || first.piece() > 0 && first.origin().link() == null))
                throw new IllegalArgumentException("Invalid first directed guidance segment");
        }
        for (int i = 0; i < spans.size(); i++) {
            var span = spans.get(i);
            if (span.sourceSegment() != from + i || span.traversal() != geometry.route().segments().get(i)
                    || (artifact.formatVersion() == PagedNavigationFile.CORRIDOR_ENVELOPE_FORMAT)
                        != (span.corridor() != null || span.entry() != null)
                    || i > 0 && !span.follows(spans.get(i - 1)))
                throw new IllegalArgumentException("Discontinuous guidance segment provenance");
            if (i > 0 && spans.get(i - 1).entry() == null && span.occurrence() != spans.get(i - 1).occurrence()
                    && nodeGates.stream().noneMatch(gate -> gate.sourceExitSegment() == span.sourceSegment()))
                throw new IllegalArgumentException("Guidance changes passage without its node gate");
        }
        NodeGateOccurrence previous = null;
        for (var gate : nodeGates) {
            long exit = gate.sourceExitSegment();
            if (gate.itineraryRevision() != itineraryRevision || exit <= from || exit > end
                    || !spans.get(Math.toIntExact(exit - from - 1)).equals(gate.incoming())
                    || !geometry.route().waypoints().get(Math.toIntExact(exit - from)).equals(gate.arrival().point().position())
                    || previous != null && (gate.gateOrdinal() != Math.incrementExact(previous.gateOrdinal())
                        || exit <= previous.sourceExitSegment() || gate.incoming().occurrence() <= previous.incoming().occurrence()))
                throw new IllegalArgumentException("Discontinuous guidance gate provenance");
            previous = gate;
        }
        if (terminal != null && !spans.isEmpty()) {
            var last = spans.getLast();
            if (last.entry() != null || !terminal.equals(last.origin()) && (!terminal.from().equals(last.origin().to())
                    || nodeGates.stream().noneMatch(gate -> gate.sourceExitSegment() == end)))
                throw new IllegalArgumentException("Terminal approach lacks its incoming node gate");
        }
    }

    static long retainedUnits(List<GuidanceSpan> spans, List<NodeGateOccurrence> gates) {
        return spans.size() + gates.size() + spans.stream().map(GuidanceSpan::corridor).filter(Objects::nonNull).distinct()
            .mapToLong(RoadIndex.DirectedCorridor::retainedUnits).sum();
    }
}
