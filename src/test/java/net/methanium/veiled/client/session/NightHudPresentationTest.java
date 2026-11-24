package net.methanium.veiled.client.session;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import net.methanium.veiled.client.presentation.NightHudPresentation;
import net.methanium.veiled.client.presentation.NightHudPresentation.Mode;
import net.methanium.veiled.game.mechanics.resolution.PublicResolutionProgress.State;
import net.methanium.veiled.game.session.state.MatchPhase;
import org.junit.jupiter.api.Test;

final class NightHudPresentationTest {
    @Test void privateInputAndFailureTakePrecedenceOverTheNormalNightLabel() {
        for (var phase : List.of(MatchPhase.NIGHT_SELECTION, MatchPhase.NIGHT_RESOLUTION)) {
            assertEquals(Mode.NIGHT, NightHudPresentation.mode(phase, State.PROCESSING, false));
            assertEquals(Mode.PRIVATE_INPUT, NightHudPresentation.mode(phase, State.PROCESSING, true));
            assertEquals(Mode.FAILURE, NightHudPresentation.mode(phase, State.FAILED, true));
        }
        assertEquals(Mode.PROCESSING, NightHudPresentation.mode(MatchPhase.FREE_DAY, State.PROCESSING, false));
    }
}
