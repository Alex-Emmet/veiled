package net.methanium.veiled.infrastructure.navigation.path;

import java.util.Objects;
import net.methanium.veiled.infrastructure.navigation.graph.TraversalType;

public record GuidanceSpan(long sourceSegment, long occurrence, PassageOrigin origin, long piece, int segment,
        RoadIndex.CorridorWitness witness, GuidedPhysicalArc physical, RoadIndex.DirectedCorridor corridor, GuidedEntryJoin entry) {
    public GuidanceSpan {
        Objects.requireNonNull(physical);
        if (sourceSegment < 0 || piece < 0 || segment < 0 || segment >= physical.endMicrosegments().size()
                || (entry == null ? occurrence < 0 || origin == null || witness == null
                    : occurrence != -1 || origin != null || witness != null || corridor != null || piece != 0
                        || sourceSegment != segment || !entry.physical().equals(physical)))
            throw new IllegalArgumentException("Invalid directed guidance segment");
    }

    GuidanceSpan(long sourceSegment, long occurrence, PassageOrigin origin, long piece, int segment,
            RoadIndex.CorridorWitness witness, GuidedPhysicalArc physical, RoadIndex.DirectedCorridor corridor) {
        this(sourceSegment, occurrence, origin, piece, segment, witness, physical, corridor, null);
    }

    TraversalType traversal() { return physical.geometry().traversal(); }
    int firstMicrosegment() { return physical.firstMicrosegment(segment); }
    int endMicrosegment() { return physical.endMicrosegments().get(segment); }

    int fromSection() {
        int section = witness.transition().fromSection();
        for (var crossing : witness.transition().crossings()) {
            if (crossing.segment() < firstMicrosegment()) section++;
        }
        return section;
    }

    int toSection() {
        int section = witness.transition().toSection();
        for (var crossing : witness.transition().crossings()) {
            if (crossing.segment() >= endMicrosegment()) section--;
        }
        return section;
    }

    boolean follows(GuidanceSpan previous) {
        if (sourceSegment != Math.incrementExact(previous.sourceSegment)) return false;
        if (previous.entry != null) {
            if (entry != null) return entry.equals(previous.entry) && segment == previous.segment + 1;
            return previous.segment + 1 == previous.physical.endMicrosegments().size() && occurrence == 0
                && piece == 0 && segment == 0 && fromSection() == 0 && origin.passage() == previous.entry.proof().passage()
                && origin.from().equals(previous.entry.proof().point())
                && witness.physical().from().equals(previous.physical.geometry().target());
        }
        if (entry != null) return false;
        if (occurrence != previous.occurrence || piece != previous.piece) {
            if (!witness.physical().from().equals(previous.physical.geometry().target())
                    || previous.endMicrosegment() != previous.physical.geometry().motion().ends().size()) return false;
        }
        if (occurrence != previous.occurrence) {
            return occurrence == Math.incrementExact(previous.occurrence) && segment == 0 && piece == 0
                && fromSection() == 0 && origin.from().equals(previous.origin.to());
        }
        if (!origin.equals(previous.origin) || !Objects.equals(corridor, previous.corridor)
                || fromSection() != previous.toSection()) return false;
        if (piece == previous.piece) return segment == previous.segment + 1 && witness.equals(previous.witness)
            && physical.equals(previous.physical);
        var transition = witness.transition();
        var previousTransition = previous.witness.transition();
        return piece == Math.incrementExact(previous.piece) && segment == 0
            && transition.corridor().equals(previousTransition.corridor()) && transition.direction() == previousTransition.direction();
    }
}
