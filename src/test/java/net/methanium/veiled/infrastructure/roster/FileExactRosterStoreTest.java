package net.methanium.veiled.infrastructure.roster;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.game.content.role.roster.calibration.ExactRosterStore.Realization;
import net.methanium.veiled.game.content.role.roster.model.RosterCounts;

class FileExactRosterStoreTest {
    @Test
    void readsEvictedRecordsAndReusesTheirIndexedKeys() {
        var counts = new RosterCounts(1, 0, 0, 0);
        var first = new Realization(List.of("first"), counts);
        var variant = new Realization(List.of("variant"), counts);

        try (var store = new FileExactRosterStore(() -> {})) {
            store.append("first", "first", 0.125, first);
            for (int index = 0; index < 1_400; index++) {
                var key = "group-" + index;
                store.append(key, "variant", index + 1, new Realization(List.of(key.repeat(60)), counts));
            }
            store.append("first", "first", 12, variant);
            store.append("first", "variant", 20, variant);

            var groups = store.groups().toList();
            assertEquals(1_401, groups.size());
            assertEquals(0.125, groups.getFirst().weight());
            assertEquals(2, groups.getFirst().realizationCount());
            assertEquals(first, groups.getFirst().realization(0));
            assertEquals(variant, groups.getFirst().realization(1));
            assertEquals(List.of("group-1399".repeat(60)), groups.getLast().realization(0).roles());
        }
    }

    @Test
    void retainsFirstWeightsAndRealizationsInEncounterOrderAcrossHashCollisions() {
        var counts = new RosterCounts(1, 0, 0, 0);
        var first = new Realization(List.of("first"), counts);
        var second = new Realization(List.of("second"), counts);
        var variant = new Realization(List.of("variant"), counts);

        try (var store = new FileExactRosterStore(() -> {})) {
            store.append("Aa", "Aa", 0.25, first);
            store.append("BB", "Aa", 0.5, second);
            store.append("Aa", "BB", 13, variant);
            store.append("Aa", "Aa", 100, second);
            store.append("BB", "Aa", 100, first);

            var groups = store.groups().toList();
            assertEquals(List.of(0.25, 0.5), groups.stream().map(group -> group.weight()).toList());
            assertEquals(2, groups.getFirst().realizationCount());
            assertEquals(first, groups.getFirst().realization(0));
            assertEquals(variant, groups.getFirst().realization(1));
            assertEquals(1, groups.getLast().realizationCount());
            assertEquals(second, groups.getLast().realization(0));
        }
    }
}
