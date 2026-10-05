package net.methanium.veiled.config.role;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.role.RosterConfiguration;
import net.methanium.veiled.game.role.RosterCounts;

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
}
