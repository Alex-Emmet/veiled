package net.methanium.veiled.config;

import net.methanium.veiled.config.model.GameConfig;
import net.methanium.veiled.config.model.GameConfigs;
import net.methanium.veiled.config.model.LocatorBarMode;
import net.methanium.veiled.config.settings.GameSettingCatalog;
import net.methanium.veiled.config.validation.GameConfigValidator;
import net.methanium.veiled.config.validation.MatchGameConfigValidator;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Set;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.content.role.roster.model.RosterConfiguration;
import net.methanium.veiled.game.content.role.roster.model.RosterCounts;

class MatchGameConfigValidatorTest {
    private static final GameConfig CONFIG = GameConfigs.standard();

    @Test void rejectsHitmanContractLargerThanEligibleRoster() {
        var config = GameSettingCatalog.require("hitmanTargetListLength").set(CONFIG, "3");
        assertHas("hitman_length_exceeds_roster", config, roster(2, 0, "hitman"), 6);
    }

    @Test void rejectsHitmanDefaultThatResolvesBelowOne() {
        assertHas("hitman_length_unresolvable", CONFIG, roster(0, 0, "hitman"), 6);
    }

    @Test void rejectsDevourerThresholdAboveOtherPlayerCount() {
        var config = GameSettingCatalog.require("devourerWinThreshold").set(CONFIG, "3");
        assertHas("devourer_threshold_exceeds_players", config, roster(5, 0, "devourer"), 3);
    }

    @Test void rejectsDemagogueThresholdAbovePlayerCount() {
        var config = GameSettingCatalog.require("demagogueExecutionThreshold").set(CONFIG, "4");
        assertHas("demagogue_threshold_exceeds_players", config, roster(5, 0, "demagogue"), 3);
    }

    @Test void ignoresHitmanConstraintWhenHitmanIsNotPossible() {
        var config = GameSettingCatalog.require("hitmanTargetListLength").set(CONFIG, "99");
        assertFalse(MatchGameConfigValidator.issues(config, roster(0, 0, "imp"), 2).stream()
            .anyMatch(issue -> issue.code().startsWith("hitman_")));
    }

    @Test void doesNotInventAnUpperBoundForHunter() {
        var config = GameSettingCatalog.require("hunterTrophyThreshold").set(CONFIG, "99");
        assertFalse(MatchGameConfigValidator.issues(config, roster(1, 0, "hunter"), 3).stream()
            .anyMatch(issue -> issue.code().equals("hunter_threshold_exceeds_roster")));
    }

    @Test void rejectsNegativePlagueInterval() {
        assertTrue(net.methanium.veiled.config.role.CoreRoleRuleSettings.PLAGUE_INFECTION_INTERVAL
            .validateConfigured(-2).stream().anyMatch(issue -> issue.code().equals("plague_interval_negative")));
    }

    @Test void rejectsNegativeHunterThresholdInsteadOfUsingDefault() {
        assertTrue(net.methanium.veiled.config.role.CoreRoleRuleSettings.HUNTER_TROPHY_THRESHOLD
            .validateConfigured(-1).stream().anyMatch(issue -> issue.code().equals("hunter_threshold_negative")));
    }

    @Test void matchFeasibilityDoesNotRepeatConfiguredRoleIssues() {
        // Deliberately invalid role rule; the canonical constructor performs no validation.
        var invalid = new GameConfig(1, 1, 1, 1, 1, 20, 1, 1, 5, 1, 5, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1,
            3, 3, 1, 5, 1.0, LocatorBarMode.DOTS, new net.methanium.veiled.config.role.RoleRuleConfig(
                java.util.Map.of("plagueInfectionInterval", "-1")));
        var configured = GameConfigValidator.issues(invalid).stream()
            .filter(issue -> issue.code().equals("plague_interval_negative")).toList();
        assertEquals(1, configured.size());
        assertTrue(MatchGameConfigValidator.issues(invalid, roster(2, 0, "plaguebearer"), 3).stream()
            .noneMatch(issue -> issue.code().equals("plague_interval_negative")));
    }

    private static void assertHas(String code, GameConfig config, RosterConfiguration roster, int players) {
        assertTrue(MatchGameConfigValidator.issues(config, roster, players).stream()
            .anyMatch(issue -> issue.code().equals(code)));
    }

    private static RosterConfiguration roster(int villagers, int burdeners, String... ids) {
        return new RosterConfiguration(new RosterCounts(villagers, burdeners, 0, 0), Set.of(ids));
    }
}
