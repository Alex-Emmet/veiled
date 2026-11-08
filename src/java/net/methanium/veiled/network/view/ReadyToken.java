package net.methanium.veiled.network.view;

import java.util.UUID;

public record ReadyToken(UUID roomEpoch, long waitingCycle, long selectionRevision, long publicRulesRevision, long rosterRevision) {
    public ReadyToken {
        java.util.Objects.requireNonNull(roomEpoch);
        if (waitingCycle<0 || selectionRevision<0 || publicRulesRevision<0 || rosterRevision<0)
            throw new IllegalArgumentException("Negative readiness revision");
    }
}
