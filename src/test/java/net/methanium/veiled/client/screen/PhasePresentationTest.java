package net.methanium.veiled.client.screen;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.client.presentation.*;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import net.methanium.veiled.client.presentation.ClientText;
import net.methanium.veiled.game.session.state.MatchPhase;
import org.junit.jupiter.api.Test;

final class PhasePresentationTest {
    @Test void meetingSubphasesUseSharedPublicLabels() throws Exception {
        for (String locale : List.of("en_us", "de_de")) try (var ignored = new LetterTranslations(locale)) {
            for (var meeting : net.methanium.veiled.game.mechanics.meeting.MeetingState.values()) {
                String key = net.methanium.veiled.client.presentation.MatchPhaseText.key(MatchPhase.MEETING, meeting);
                assertFalse(net.methanium.veiled.client.presentation.MatchPhaseText.text(MatchPhase.MEETING, meeting).getString().contains("hud.veiled.phase."), key);
            }
        }
        assertEquals("execution_positioning", net.methanium.veiled.client.presentation.MatchPhaseText.key(MatchPhase.MEETING,
            net.methanium.veiled.game.mechanics.meeting.MeetingState.EXECUTION_POSITIONING));
        assertEquals("meeting_finished", net.methanium.veiled.client.presentation.MatchPhaseText.key(MatchPhase.MEETING,
            net.methanium.veiled.game.mechanics.meeting.MeetingState.FINISHED));
    }

    @Test
    void everyMatchPhaseHasPlayerFacingTextInBothLanguages() throws Exception {
        for (String locale : List.of("en_us", "de_de")) {
            try (var ignored = new LetterTranslations(locale)) {
                for (MatchPhase phase : MatchPhase.values()) {
                    String text = ClientText.phase(phase).getString();
                    assertFalse(text.isBlank(), phase.name());
                    assertFalse(text.contains("phase.veiled."), phase.name());
                }
                assertEquals(locale.equals("en_us") ? "Preparing" : "Vorbereitung",
                    ClientText.phase(MatchPhase.STARTING).getString());
                assertEquals(locale.equals("en_us") ? "Night" : "Nacht",
                    ClientText.phase(MatchPhase.NIGHT_SELECTION).getString());
                assertEquals(ClientText.phase(MatchPhase.NIGHT_SELECTION).getString(),
                    ClientText.phase(MatchPhase.NIGHT_RESOLUTION).getString());
            }
        }
    }
}
