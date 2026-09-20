package net.methanium.veiled.config;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;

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
        ArchetypePreset preset = PRESETS.get(id);
        if (preset == null) {
            throw new IllegalArgumentException("Unknown preset: " + id);
        }
        return preset;
    }

    public static Collection<ArchetypePreset> all() {
        return PRESETS.values();
    }

    public static void initialize() {
        if (!PRESETS.isEmpty()) {
            return;
        }

        register(new ArchetypePreset(
            "development",
            Map.of(
                8, new RosterCounts(4, 1, 1, 2),
                9, new RosterCounts(5, 1, 1, 2)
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
                "grandmother", "gambler", "gossip", "oracle", "clockmaker", "juggler", "sage",
                "town_crier", "flowergirl", "dreamer", "coroner", "artist", "savant", "butler", "drunk", "recluse",
                "saint", "moonchild", "tinker", "poisoner", "spy", "scarlet_woman", "baron",
                "godfather", "assassin", "witch", "imp", "shabaloth", "po", "greater_imp"
            )
        ));
    }
}
