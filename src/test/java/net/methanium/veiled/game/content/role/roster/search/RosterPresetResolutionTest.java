package net.methanium.veiled.game.content.role.roster.search;

import net.methanium.veiled.game.content.*;

import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.transition.*;
import net.methanium.veiled.game.content.role.setup.*;
import net.methanium.veiled.game.content.role.roster.model.*;
import net.methanium.veiled.game.content.role.roster.search.*;
import net.methanium.veiled.game.content.role.roster.calibration.*;


import static org.junit.jupiter.api.Assertions.assertEquals;
import java.util.Map;
import java.util.Set;
import net.methanium.veiled.config.presets.RosterPreset;
import net.methanium.veiled.game.content.ContentCatalog;
import org.junit.jupiter.api.Test;

class RosterPresetResolutionTest {
    @Test void resolvesPresetToExactIndependentConfiguration() {
        net.methanium.veiled.game.mechanics.ability.definition.AbilityRegistry.initialize();
        net.methanium.veiled.game.content.core.CoreAbilities.initialize();
        RoleRegistry.initialize();
        net.methanium.veiled.game.content.core.CoreRoles.initialize();
        var content = ContentCatalog.fromRegistries();
        var preset = RosterPreset.explicit("test", Map.of(5, new RosterCounts(3, 0, 1, 1)),
            Set.of("washerwoman", "chef", "poisoner", "imp", "greater_imp"));
        RosterConfiguration resolved = content.resolvePreset(preset, 5);
        assertEquals(new RosterCounts(3, 0, 1, 1), resolved.publicCounts());
        assertEquals(preset.configuredRoleIds(), resolved.possibleRoleIds());
    }
}
