package net.methanium.veiled.game.role;

import static org.junit.jupiter.api.Assertions.assertEquals;
import java.util.Map;
import java.util.Set;
import net.methanium.veiled.config.RosterPreset;
import net.methanium.veiled.game.ContentCatalog;
import org.junit.jupiter.api.Test;

class RosterPresetResolutionTest {
    @Test void resolvesPresetToExactIndependentConfiguration() {
        net.methanium.veiled.game.ability.AbilityRegistry.initialize();
        net.methanium.veiled.game.core.CoreAbilities.initialize();
        RoleRegistry.initialize();
        net.methanium.veiled.game.core.CoreRoles.initialize();
        var content = ContentCatalog.fromRegistries();
        var preset = RosterPreset.explicit("test", Map.of(5, new RosterCounts(3, 0, 1, 1)),
            Set.of("washerwoman", "chef", "poisoner", "imp", "greater_imp"));
        RosterConfiguration resolved = content.resolvePreset(preset, 5);
        assertEquals(new RosterCounts(3, 0, 1, 1), resolved.publicCounts());
        assertEquals(preset.configuredRoleIds(), resolved.possibleRoleIds());
    }
}
