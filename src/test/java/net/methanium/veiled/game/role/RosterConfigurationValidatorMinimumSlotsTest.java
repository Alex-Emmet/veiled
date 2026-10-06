package net.methanium.veiled.game.role;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Set;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.ContentCatalog;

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
