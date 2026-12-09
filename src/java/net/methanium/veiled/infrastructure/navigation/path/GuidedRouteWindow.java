package net.methanium.veiled.infrastructure.navigation.path;

import java.util.List;
import java.util.Objects;
import net.methanium.veiled.infrastructure.navigation.page.NavigationArtifactIdentity;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.path.GuidanceJourney.JourneyWindow;
import net.methanium.veiled.infrastructure.navigation.search.RouteWindow;
import net.methanium.veiled.map.model.position.PositionTarget;

// The guarantee says whether the itinerary behind this window was checked to the destination or only to a prefix boundary.
public record GuidedRouteWindow(RouteWindow geometry, NavigationArtifactIdentity artifact, long itineraryRevision,
        List<GuidanceSpan> spans, List<NodeGateOccurrence> nodeGates, PassageOrigin terminal, PositionTarget terminalTarget,
        RouteGuarantee guarantee) implements JourneyWindow {
    public GuidedRouteWindow {
        Objects.requireNonNull(geometry);
        Objects.requireNonNull(artifact);
        Objects.requireNonNull(guarantee);
        spans = List.copyOf(spans);
        nodeGates = List.copyOf(nodeGates);
        if (!PagedNavigationFile.nodeGateProofs(artifact.formatVersion()) || itineraryRevision < 0
                || spans.size() != geometry.route().segments().size()
                || geometry.last() != (terminal != null) || (terminal != null) != (terminalTarget != null)
                || terminal != null && terminal.destination() == null
                || spans.isEmpty() && terminal == null || terminal != null && guarantee != RouteGuarantee.FULLY_VALIDATED)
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
            var physical = span.physical();
            var passage = physical.geometry().passage();
            var segmentStart = span.segment() == 0 ? physical.source().position() : passage.get(span.segment() - 1);
            if (span.sourceSegment() != from + i || span.traversal() != geometry.route().segments().get(i)
                    || !segmentStart.equals(geometry.route().waypoints().get(i))
                    || !passage.get(span.segment()).equals(geometry.route().waypoints().get(i + 1))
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

    public boolean continues(GuidedRouteWindow previous) {
        long offset = geometry.startSegment() - previous.geometry.startSegment();
        if (previous.geometry.last() || !artifact.equals(previous.artifact) || itineraryRevision != previous.itineraryRevision
                || offset <= 0 || offset >= previous.spans.size()) return false;
        int first = Math.toIntExact(offset);
        int overlap = previous.spans.size() - first;
        if (overlap > spans.size() || overlap == spans.size() && !geometry.last()
                || !previous.spans.subList(first, previous.spans.size()).equals(spans.subList(0, overlap))
                || !previous.geometry.route().waypoints().subList(first, previous.spans.size() + 1)
                    .equals(geometry.route().waypoints().subList(0, overlap + 1))) return false;

        double startDistance = previous.geometry.startDistance();
        for (int i = 0; i < first; i++) startDistance += previous.geometry.route().segmentVector(i).length();
        if (geometry.startDistance() != startDistance) return false;

        long end = Math.addExact(geometry.startSegment(), overlap);
        var oldGates = previous.nodeGates.stream().filter(gate -> gate.sourceExitSegment() > geometry.startSegment()).toList();
        var newGates = nodeGates.stream().filter(gate -> gate.sourceExitSegment() <= end).toList();
        return oldGates.equals(newGates);
    }

    public long retainedUnits() { return retainedUnits(spans, nodeGates); }

    static long retainedUnits(List<GuidanceSpan> spans, List<NodeGateOccurrence> gates) {
        return spans.size() + gates.size() + spans.stream().map(GuidanceSpan::corridor).filter(Objects::nonNull).distinct()
            .mapToLong(RoadIndex.DirectedCorridor::retainedUnits).sum();
    }
}
