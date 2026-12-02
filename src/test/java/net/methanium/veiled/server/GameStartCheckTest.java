package net.methanium.veiled.server;

import net.methanium.veiled.server.setup.*;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.methanium.veiled.map.validation.IssueSeverity;
import net.methanium.veiled.map.validation.ValidationIssue;
import org.junit.jupiter.api.Test;

class GameStartCheckTest {
    @Test void compatibilityWarningsDoNotBlockStartButErrorsDo() {
        var warning = new ValidationIssue(IssueSeverity.WARNING,
            "roster.synergy.no_instigator_night_kill.unusable.guaranteed", "roster", List.of("sage"));
        assertTrue(new GameStartCheck(List.of(), Set.of(), Map.of(), List.of(warning)).ready());
        var error = new ValidationIssue(IssueSeverity.ERROR, "roster.player_count", "roster");
        assertFalse(new GameStartCheck(List.of(), Set.of(), Map.of(), List.of(warning, error)).ready());
    }
}
