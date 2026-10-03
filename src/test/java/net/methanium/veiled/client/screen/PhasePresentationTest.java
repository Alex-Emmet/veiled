package net.methanium.veiled.client.screen;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import net.methanium.veiled.client.ClientText;
import net.methanium.veiled.game.MatchPhase;
import org.junit.jupiter.api.Test;

final class PhasePresentationTest {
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
