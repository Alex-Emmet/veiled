package net.methanium.veiled.game.role;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.Set;
import net.methanium.veiled.game.ContentCatalog;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class RosterConfigurationValidatorTest {
    private ContentCatalog content;
    private RosterConfigurationValidator validator;

    @BeforeEach void setup() {
        net.methanium.veiled.game.ability.AbilityRegistry.initialize();
        net.methanium.veiled.game.core.CoreAbilities.initialize();
        RoleRegistry.initialize();
        net.methanium.veiled.game.core.CoreRoles.initialize();
        content = ContentCatalog.fromRegistries();
        validator = new RosterConfigurationValidator(content, new RosterPlanner(content));
    }

    @Test void rejectsCountTotalDifferentFromPlayers() {
        var result = validator.validate(new RosterConfiguration(new RosterCounts(3, 1, 0, 1), validRolePool()), 6);
        assertFalse(result.valid());
        assertTrue(result.issues().stream().anyMatch(issue -> issue.code().equals("roster.player_count")));
    }

    @Test void rejectsPubliclyGuaranteedRole() {
        var result = validator.validate(new RosterConfiguration(new RosterCounts(2, 1, 0, 1), Set.of(
            "washerwoman", "chef", "monk", "empath", "butler", "saint", "recluse", "imp")), 4);
        assertFalse(result.valid());
        assertEquals(Set.of("imp"), result.guaranteedRoles());
        assertTrue(result.issues().stream().anyMatch(issue -> issue.code().equals("roster.guaranteed.imp")));
    }

    @Test void alternativeInstigatorRemovesGuarantee() {
        var result = validator.validate(new RosterConfiguration(new RosterCounts(2, 1, 0, 1), Set.of(
            "washerwoman", "chef", "monk", "empath", "butler", "saint", "recluse", "imp", "greater_imp")), 4);
        assertFalse(result.guaranteedRoles().contains("imp"));
    }

    @Test void rejectsZeroInstigatorBaseSlots() {
        var result = validator.validate(new RosterConfiguration(new RosterCounts(4, 1, 0, 0), validRolePool()), 5);
        assertTrue(result.issues().stream().anyMatch(issue -> issue.code().equals("roster.instigator.required")));
    }

    @Test void rejectsChefWithSingletonPublicDomain() {
        var configuration = new RosterConfiguration(new RosterCounts(4, 0, 0, 1), Set.of(
            "chef", "washerwoman", "monk", "empath", "fortune_teller", "undertaker", "imp", "greater_imp"));
        var result = validator.validate(configuration, 5);
        assertTrue(result.issues().stream().anyMatch(issue -> issue.code().equals("roster.information.chef_singleton")));
    }

    @Test void rejectsClockmakerWithoutPossibleAccomplice() {
        var configuration = new RosterConfiguration(new RosterCounts(4, 0, 0, 1), Set.of(
            "clockmaker", "washerwoman", "monk", "empath", "fortune_teller", "undertaker", "imp", "greater_imp"));
        var result = validator.validate(configuration, 5);
        assertTrue(result.issues().stream().anyMatch(issue -> issue.code().equals("roster.information.clockmaker_singleton")));
    }

    private static Set<String> validRolePool() {
        return Set.of("washerwoman", "chef", "monk", "empath", "butler", "saint", "recluse", "imp", "po");
    }
}
