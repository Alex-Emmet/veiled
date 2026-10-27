package net.methanium.veiled.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.ContentCatalog;
import net.methanium.veiled.game.ability.AbilityRegistry;
import net.methanium.veiled.game.role.RoleRegistry;
import net.methanium.veiled.game.role.RosterConfigurationValidator;
import net.methanium.veiled.game.role.RosterCounts;
import net.methanium.veiled.game.role.RosterPlanner;

class WaitingRosterConfigurationEditorTest {
    @Test void roleFamiliesCanBeEnabledAndDisabledThroughOneVisibleEntry() {
        var empty = editor.disableAll(editor.applyPreset("auto_standard", 10));
        for (var family : java.util.List.of(net.methanium.veiled.game.role.RoleFamilies.GOON,
                net.methanium.veiled.game.role.RoleFamilies.POTENTIAL_MAN)) {
            var id = family.stream().sorted().findFirst().orElseThrow();
            var enabled = editor.setRoleEnabled(empty, id, true);
            assertTrue(enabled.configuration().possibleRoleIds().containsAll(family));
            var disabled = editor.setRoleEnabled(enabled, id, false);
            assertTrue(java.util.Collections.disjoint(disabled.configuration().possibleRoleIds(), family));
        }
    }

    private WaitingRosterConfigurationEditor editor;
    private RosterConfigurationValidator validator;

    @BeforeEach
    void setUp() {
        AbilityRegistry.initialize();
        RoleRegistry.initialize();
        PresetRegistry.initialize();
        ContentCatalog content = ContentCatalog.fromRegistries();
        editor = new WaitingRosterConfigurationEditor(content);
        validator = new RosterConfigurationValidator(content, new RosterPlanner(content));
    }

    @Test
    void applyingPresetCreatesExactConfiguration() {
        WaitingRosterConfig result = editor.applyPreset("auto_standard", 10);
        assertEquals("auto_standard", result.sourcePresetId());
        assertEquals(new RosterCounts(6, 2, 1, 1), result.configuration().publicCounts());
    }

    @Test
    void manualRoleEditMakesConfigurationCustom() {
        WaitingRosterConfig preset = editor.applyPreset("auto_standard", 10);
        WaitingRosterConfig edited = editor.setRoleEnabled(preset, "shabaloth", true);
        assertNull(edited.sourcePresetId());
        assertTrue(edited.configuration().possibleRoleIds().contains("shabaloth"));
    }

    @Test
    void manualCountEditMakesConfigurationCustom() {
        WaitingRosterConfig preset = editor.applyPreset("auto_standard", 10);
        WaitingRosterConfig edited = editor.setCounts(preset, new RosterCounts(5, 3, 1, 1));
        assertNull(edited.sourcePresetId());
    }

    @Test
    void playerCountChangesDoNotReapplyPreset() {
        WaitingRosterConfig configured = editor.applyPreset("auto_standard", 10);
        var snapshot = configured.configuration();
        var result = validator.validate(snapshot, 9);
        assertTrue(result.issues().stream().anyMatch(issue -> issue.code().equals("roster.player_count")));
        assertEquals(new RosterCounts(6, 2, 1, 1), snapshot.publicCounts());
    }
}
