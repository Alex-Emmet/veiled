package net.methanium.veiled.client.presentation;

import net.methanium.veiled.game.mechanics.resolution.PublicResolutionProgress;
import net.methanium.veiled.game.session.state.MatchPhase;

public final class NightHudPresentation {
    public enum Mode { FAILURE, PRIVATE_INPUT, NIGHT, PROCESSING, PHASE }

    private NightHudPresentation() {}

    public static Mode mode(MatchPhase phase, PublicResolutionProgress.State progress, boolean answerablePrompt) {
        if (progress == PublicResolutionProgress.State.FAILED) return Mode.FAILURE;
        if (phase == MatchPhase.NIGHT_SELECTION || phase == MatchPhase.NIGHT_RESOLUTION)
            return answerablePrompt ? Mode.PRIVATE_INPUT : Mode.NIGHT;
        if (progress == PublicResolutionProgress.State.PROCESSING)
            return answerablePrompt ? Mode.PRIVATE_INPUT : Mode.PROCESSING;
        return Mode.PHASE;
    }
}
