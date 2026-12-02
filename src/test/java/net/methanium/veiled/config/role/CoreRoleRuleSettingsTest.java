package net.methanium.veiled.config.role;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.Set;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.content.role.roster.model.RosterConfiguration;
import net.methanium.veiled.game.content.role.roster.model.RosterCounts;

class CoreRoleRuleSettingsTest {
    @Test
    void resolvesCurrentRosterDefaults() {
        var roster = new RosterConfiguration(new RosterCounts(4, 1, 1, 1), Set.of("hitman", "devourer"));
        assertEquals(3, CoreRoleRuleSettings.HITMAN_TARGET_LIST_LENGTH.resolve(
            CoreRoleRuleSettings.defaults(), roster));
        assertEquals(4, CoreRoleRuleSettings.DEVOURER_WIN_THRESHOLD.resolve(
            CoreRoleRuleSettings.defaults(), roster));
    }

    @Test
    void publicRuleDefinitionsReferToRegisteredRoleSettings() {
        var ids = CoreRoleRuleSettings.all().stream().map(RoleRuleSetting::id).collect(java.util.stream.Collectors.toSet());
        var referenced = java.util.List.of("generalDayNumber", "hitmanTargetListLength", "hitmanPublicTargetList",
            "hunterTrophyThreshold", "devourerWinThreshold", "plagueInfectionInterval",
            "plagueSpreadBothDirections", "martyrStartDay", "demagogueExecutionThreshold",
            "provocateurCopiesNightInformation");
        assertTrue(ids.containsAll(referenced));
    }

    @Test
    void zeroAutomaticSemanticsAreExplicit() {
        var hitman = net.methanium.veiled.config.settings.GameSettingCatalog.require("hitmanTargetListLength");
        var hunter = net.methanium.veiled.config.settings.GameSettingCatalog.require("hunterTrophyThreshold");
        var plague = net.methanium.veiled.config.settings.GameSettingCatalog.require("plagueInfectionInterval");
        assertTrue(hitman.isAutomaticValue(hitman.parse("0")));
        assertTrue(hunter.isAutomaticValue(hunter.parse("0")));
        assertFalse(plague.isAutomaticValue(plague.parse("0")));
        assertFalse(plague.isAutomaticValue(plague.parse("1")));
    }

    @Test
    void configuredNegativeValuesKeepSpecificIssues() {
        var issues = CoreRoleRuleSettings.PLAGUE_INFECTION_INTERVAL.validateConfigured(-1);
        assertEquals(1, issues.size());
        assertEquals("plague_interval_negative", issues.getFirst().code());
    }
}
