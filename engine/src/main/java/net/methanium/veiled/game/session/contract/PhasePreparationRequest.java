package net.methanium.veiled.game.session.contract;

import net.methanium.veiled.game.session.state.MatchId;
import net.methanium.veiled.game.session.state.MatchPhase;

public record PhasePreparationRequest(MatchId match, MatchPhase source, long sourceRevision,
        MatchPhase target, long sequence) {}
