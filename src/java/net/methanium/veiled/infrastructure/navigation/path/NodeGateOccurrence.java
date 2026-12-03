package net.methanium.veiled.infrastructure.navigation.path;

import java.util.UUID;

public record NodeGateOccurrence(long itineraryRevision, long gateOrdinal, GuidanceSpan incoming, RoadIndex.Point arrival) {
    public NodeGateOccurrence {
        if (itineraryRevision < 0 || gateOrdinal < 0 || arrival.gate() == null || incoming.entry() != null
                || !arrival.point().id().equals(incoming.origin().to()))
            throw new IllegalArgumentException("Invalid directed node gate occurrence");
    }

    public UUID pointId() { return arrival.point().id(); }
    long sourceExitSegment() { return Math.incrementExact(incoming.sourceSegment()); }
}
