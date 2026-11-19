package net.methanium.veiled.game.content.role.roster.search;

import net.methanium.veiled.game.content.*;

import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.transition.*;
import net.methanium.veiled.game.content.role.setup.*;
import net.methanium.veiled.game.content.role.roster.model.*;
import net.methanium.veiled.game.content.role.roster.search.*;
import net.methanium.veiled.game.content.role.roster.calibration.*;


import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.Set;
import net.methanium.veiled.game.content.ContentCatalog;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class RosterConfigurationValidatorTest {
    private ContentCatalog content;
    private RosterConfigurationValidator validator;

    @BeforeEach void setup() {
        content = net.methanium.veiled.game.fixtures.TestSessionFactory.initializeCoreContent();
        validator = new RosterConfigurationValidator(content, new RosterPlanner(content));
    }

    @Test void rejectsCountTotalDifferentFromPlayers() {
        var result = validator.validate(new RosterConfiguration(new RosterCounts(3, 1, 0, 1), validRolePool()), 6);
        assertFalse(result.valid());
        assertTrue(result.issues().stream().anyMatch(issue -> issue.code().equals("roster.player_count")));
    }

    @Test void allowsPubliclyGuaranteedImp() {
        var result = validator.validate(new RosterConfiguration(new RosterCounts(2, 1, 0, 1), Set.of(
            "washerwoman", "chef", "monk", "empath", "butler", "saint", "recluse", "imp")), 4);
        assertTrue(result.valid());
        assertEquals(Set.of("imp"), result.guaranteedRoles());
        assertTrue(result.issues().isEmpty());
    }

    @Test void alternativeInstigatorRemovesGuarantee() {
        var result = validator.validate(new RosterConfiguration(new RosterCounts(2, 1, 0, 1), Set.of(
            "washerwoman", "chef", "monk", "empath", "butler", "saint", "recluse", "imp", "greater_imp")), 4);
        assertFalse(result.guaranteedRoles().contains("imp"));
    }

    @Test void rejectsZeroInstigatorBaseSlots() {
        var result = validator.validate(new RosterConfiguration(new RosterCounts(4, 1, 0, 0), validRolePool()), 5);
        assertTrue(result.issues().stream().anyMatch(issue -> issue.code().equals("roster.instigator_required")));
    }

    @Test void acceptsChefWithSingletonPublicDomain() {
        var configuration = new RosterConfiguration(new RosterCounts(4, 0, 0, 1), Set.of(
            "chef", "washerwoman", "monk", "empath", "fortune_teller", "undertaker", "imp", "greater_imp"));
        var result = validator.validate(configuration, 5);
        assertTrue(result.valid(), result.issues().toString());
    }

    @Test void acceptsClockmakerWithoutPossibleAccomplice() {
        var configuration = new RosterConfiguration(new RosterCounts(4, 0, 0, 1), Set.of(
            "clockmaker", "washerwoman", "monk", "empath", "fortune_teller", "undertaker", "imp", "greater_imp"));
        var result = validator.validate(configuration, 5);
        assertTrue(result.valid(), result.issues().toString());
    }

    private static Set<String> validRolePool() {
        return Set.of("washerwoman", "chef", "monk", "empath", "butler", "saint", "recluse", "imp", "po");
    }
}
