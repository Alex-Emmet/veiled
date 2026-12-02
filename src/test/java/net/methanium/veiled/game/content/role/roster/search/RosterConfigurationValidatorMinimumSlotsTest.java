package net.methanium.veiled.game.content.role.roster.search;

import net.methanium.veiled.game.content.*;

import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.transition.*;
import net.methanium.veiled.game.content.role.setup.*;
import net.methanium.veiled.game.content.role.roster.model.*;
import net.methanium.veiled.game.content.role.roster.search.*;
import net.methanium.veiled.game.content.role.roster.calibration.*;


import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Set;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.content.ContentCatalog;

class RosterConfigurationValidatorMinimumSlotsTest {
    @Test
    void minimumVillagerBurdenerSlotsAggregatesAcrossPublicScenarios() {
        var content = ContentCatalog.fromRegistries();
        var validator = new RosterConfigurationValidator(content, new RosterPlanner(content));
        // Baron shifts two slots between Villagers and Burdeners; the sum is stable across scenarios.
        var configuration = new RosterConfiguration(new RosterCounts(3, 0, 1, 1),
            Set.of("washerwoman", "chef", "monk", "empath", "fortune_teller",
                "butler", "saint", "recluse", "drunk", "baron", "poisoner", "imp"));

        int minimum = validator.minimumVillagerBurdenerSlots(configuration, 5);

        assertEquals(3, minimum);
    }

    @Test
    void returnsZeroWhenNoLegalRosterExists() {
        var content = ContentCatalog.fromRegistries();
        var validator = new RosterConfigurationValidator(content, new RosterPlanner(content));
        var configuration = new RosterConfiguration(new RosterCounts(0, 0, 0, 1),
            Set.of("imp"));

        assertEquals(0, validator.minimumVillagerBurdenerSlots(configuration, 1));
    }
}
