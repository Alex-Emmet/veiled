package net.methanium.veiled.game.mechanics.win.evidence;

import net.methanium.veiled.game.mechanics.win.model.*;
import net.methanium.veiled.game.mechanics.win.rules.*;

import net.methanium.veiled.game.session.state.*;

import java.util.LinkedHashSet;
import java.util.Set;
import net.methanium.veiled.game.session.state.GameSession;

public final class WinTraceRecorder {
    private Set<WinBlocker> blockers = Set.of();
    private Set<WinTraceFact> blocked = Set.of();

    public void recordChangedEvaluation(GameSession session, WinEvaluation evaluation) {
        Set<WinBlocker> nextBlockers = new LinkedHashSet<>(evaluation.blockers());
        Set<WinTraceFact> nextBlocked = new LinkedHashSet<>();
        for (var claim : evaluation.blockedClaims()) for (var blocker : claim.blockers())
            nextBlocked.add(new WinTraceFact(WinTraceFact.Kind.CLAIM_BLOCKED, blocker, claim.claim()));
        for (var blocker : nextBlockers) if (!blockers.contains(blocker))
            session.ledger().causalFact(session.factContext(), new WinTraceFact(WinTraceFact.Kind.ACTIVATED, blocker, null));
        for (var fact : nextBlocked) if (!blocked.contains(fact))
            session.ledger().causalFact(session.factContext(), fact);
        for (var fact : blocked) if (!nextBlocked.contains(fact))
            session.ledger().causalFact(session.factContext(),
                new WinTraceFact(evaluation.candidates().contains(fact.claim())
                    ? WinTraceFact.Kind.RELEASED : WinTraceFact.Kind.CLAIM_WITHDRAWN, fact.blocker(), fact.claim()));
        for (var blocker : blockers) if (!nextBlockers.contains(blocker))
            session.ledger().causalFact(session.factContext(), new WinTraceFact(WinTraceFact.Kind.RELEASED, blocker, null));
        blockers = nextBlockers;
        blocked = nextBlocked;
    }
}
