package net.methanium.veiled.config;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.role.RosterCounts;

public final class PresetRegistry {
    private static final Map<String, ArchetypePreset> PRESETS =
        new LinkedHashMap<>();

    private PresetRegistry() {}

    public static void register(ArchetypePreset preset) {
        if (PRESETS.putIfAbsent(preset.id(), preset) != null) {
            throw new IllegalArgumentException(
                "Duplicate preset: " + preset.id()
            );
        }
    }

    public static ArchetypePreset get(String id) {
        ArchetypePreset preset = find(id);
        if (preset == null) {
            throw new IllegalArgumentException("Unknown preset: " + id);
        }
        return preset;
    }

    public static ArchetypePreset find(String id) {
        return PRESETS.get(id);
    }

    public static Collection<ArchetypePreset> all() {
        return PRESETS.values();
    }

    public static void initialize() {
        if (!PRESETS.isEmpty()) {
            return;
        }

        register(new ArchetypePreset(
            "auto_standard",
            PresetMode.AUTO,
            Map.ofEntries(
                Map.entry(5, new RosterCounts(3, 0, 1, 1)), Map.entry(6, new RosterCounts(3, 1, 1, 1)),
                Map.entry(7, new RosterCounts(4, 1, 1, 1)), Map.entry(8, new RosterCounts(5, 1, 1, 1)),
                Map.entry(9, new RosterCounts(5, 2, 1, 1)), Map.entry(10, new RosterCounts(6, 2, 1, 1)),
                Map.entry(11, new RosterCounts(7, 2, 1, 1)), Map.entry(12, new RosterCounts(7, 2, 2, 1)),
                Map.entry(13, new RosterCounts(8, 2, 2, 1)), Map.entry(14, new RosterCounts(9, 2, 2, 1)),
                Map.entry(15, new RosterCounts(10, 2, 2, 1))),
            Set.of(), 3
        ));
        register(new ArchetypePreset(
            "auto_burdener_heavy",
            PresetMode.AUTO,
            Map.ofEntries(
                Map.entry(6, new RosterCounts(3, 1, 1, 1)),
                Map.entry(7, new RosterCounts(3, 2, 1, 1)),
                Map.entry(8, new RosterCounts(4, 2, 1, 1)),
                Map.entry(9, new RosterCounts(5, 2, 1, 1)),
                Map.entry(10, new RosterCounts(5, 3, 1, 1)),
                Map.entry(11, new RosterCounts(6, 3, 1, 1)),
                Map.entry(12, new RosterCounts(7, 2, 2, 1))),
            Set.of(), 3
        ));
        register(new ArchetypePreset(
            "auto_accomplice_heavy",
            PresetMode.AUTO,
            Map.ofEntries(
                Map.entry(7, new RosterCounts(4, 1, 1, 1)),
                Map.entry(8, new RosterCounts(4, 1, 2, 1)),
                Map.entry(9, new RosterCounts(5, 1, 2, 1)),
                Map.entry(10, new RosterCounts(6, 1, 2, 1)),
                Map.entry(11, new RosterCounts(6, 2, 2, 1)),
                Map.entry(12, new RosterCounts(7, 2, 2, 1))),
            Set.of(), 3
        ));
        register(new ArchetypePreset(
            "development",
            Map.of(
                8, new RosterCounts(3, 2, 2, 1),
                9, new RosterCounts(4, 2, 2, 1)
            ),
            java.util.Set.of(
                "test_villager_a",
                "test_villager_b",
                "test_villager_c",
                "test_villager_d",
                "test_villager_e",
                "test_villager_f",
                "test_roster_modifier",
                "test_vote_dependent",
                "test_burdener",
                "test_accomplice",
                "test_instigator_a",
                "test_instigator_b",
                "washerwoman", "librarian", "investigator", "chef", "empath", "fortune_teller",
                "undertaker", "monk", "ravenkeeper", "virgin", "slayer", "soldier", "mayor",
                "grandmother", "gambler", "oracle", "clockmaker", "juggler", "sage",
                "town_crier", "flowergirl", "dreamer", "coroner", "butler", "drunk", "recluse",
                "saint", "moonchild", "poisoner", "spy", "scarlet_woman", "baron",
                "godfather", "assassin", "witch", "imp", "shabaloth", "po", "greater_imp"
            )
        ));
    }
}
