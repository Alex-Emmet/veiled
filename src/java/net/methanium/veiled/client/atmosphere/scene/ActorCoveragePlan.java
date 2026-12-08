package net.methanium.veiled.client.atmosphere.scene;

import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import net.methanium.veiled.client.atmosphere.scene.ActorCandidatePlanner.Candidate;
import net.methanium.veiled.client.atmosphere.scene.ActorChangeJournal.Bounds;

record ActorCoveragePlan<T>(List<Candidate<T>> detailed, List<Candidate<T>> evicted, boolean discoveryStopped) {
    ActorCoveragePlan {
        detailed = List.copyOf(detailed);
        evicted = List.copyOf(evicted);
    }

    record Envelope(Bounds bounds, boolean unbounded) {
        static final Envelope EMPTY = new Envelope(null, false);
        static final Envelope UNBOUNDED = new Envelope(null, true);
    }

    record Remainder(Bounds bounds, int bounded, int unsupported, boolean admissionStopped) {
        boolean unbounded() {
            return unsupported > 0 || admissionStopped;
        }
    }

    Remainder boundEvictions(Function<T, Envelope> probe, BooleanSupplier admit) {
        Bounds merged = null;
        int bounded = 0, unsupported = 0;
        for (var candidate : evicted) {
            if (!admit.getAsBoolean()) return new Remainder(merged, bounded, unsupported, true);
            var envelope = probe.apply(candidate.source());
            if (envelope.unbounded()) {
                unsupported++;
            } else if (envelope.bounds() != null) {
                merged = merged == null ? envelope.bounds() : merged.union(envelope.bounds());
                bounded++;
            }
        }
        return new Remainder(merged, bounded, unsupported, false);
    }
}
