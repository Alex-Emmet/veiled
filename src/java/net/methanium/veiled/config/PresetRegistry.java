package net.methanium.veiled.config;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.role.RosterCounts;

public final class PresetRegistry {
    private static final Map<String, RosterPreset> PRESETS =
        new LinkedHashMap<>();

    private PresetRegistry() {}

    public static void register(RosterPreset preset) {
        if (PRESETS.putIfAbsent(preset.id(), preset) != null) {
            throw new IllegalArgumentException(
                "Duplicate preset: " + preset.id()
            );
        }
    }

    public static RosterPreset get(String id) {
        RosterPreset preset = find(id);
        if (preset == null) {
            throw new IllegalArgumentException("Unknown preset: " + id);
        }
        return preset;
    }

    public static RosterPreset find(String id) {
        return PRESETS.get(id);
    }

    public static Collection<RosterPreset> all() {
        return PRESETS.values();
    }

    public static void initialize() {
        if (!PRESETS.isEmpty()) {
            return;
        }

        register(RosterPreset.auto(
            "auto_standard",
            Map.ofEntries(
                Map.entry(5, new RosterCounts(3, 0, 1, 1)), Map.entry(6, new RosterCounts(3, 1, 1, 1)),
                Map.entry(7, new RosterCounts(4, 1, 1, 1)), Map.entry(8, new RosterCounts(5, 1, 1, 1)),
                Map.entry(9, new RosterCounts(5, 2, 1, 1)), Map.entry(10, new RosterCounts(6, 2, 1, 1)),
                Map.entry(11, new RosterCounts(7, 2, 1, 1)), Map.entry(12, new RosterCounts(7, 2, 2, 1)),
                Map.entry(13, new RosterCounts(8, 2, 2, 1)), Map.entry(14, new RosterCounts(9, 2, 2, 1)),
                Map.entry(15, new RosterCounts(10, 2, 2, 1))),
            3, Set.of("greater_imp")
        ));
        register(RosterPreset.auto(
            "auto_burdener_heavy",
            Map.ofEntries(
                Map.entry(6, new RosterCounts(3, 1, 1, 1)),
                Map.entry(7, new RosterCounts(3, 2, 1, 1)),
                Map.entry(8, new RosterCounts(4, 2, 1, 1)),
                Map.entry(9, new RosterCounts(5, 2, 1, 1)),
                Map.entry(10, new RosterCounts(5, 3, 1, 1)),
                Map.entry(11, new RosterCounts(6, 3, 1, 1)),
                Map.entry(12, new RosterCounts(7, 2, 2, 1))),
            3, Set.of("greater_imp")
        ));
        register(RosterPreset.auto(
            "auto_accomplice_heavy",
            Map.ofEntries(
                Map.entry(7, new RosterCounts(4, 1, 1, 1)),
                Map.entry(8, new RosterCounts(4, 1, 2, 1)),
                Map.entry(9, new RosterCounts(5, 1, 2, 1)),
                Map.entry(10, new RosterCounts(6, 1, 2, 1)),
                Map.entry(11, new RosterCounts(6, 2, 2, 1)),
                Map.entry(12, new RosterCounts(7, 2, 2, 1))),
            3, Set.of("greater_imp")
        ));
        register(RosterPreset.explicit(
            "simple_standard",
            Map.ofEntries(
                Map.entry(7, new RosterCounts(4, 1, 1, 1)),
                Map.entry(8, new RosterCounts(4, 1, 2, 1)),
                Map.entry(9, new RosterCounts(4, 2, 2, 1)),
                Map.entry(10, new RosterCounts(5, 2, 2, 1)),
                Map.entry(11, new RosterCounts(5, 2, 3, 1)),
                Map.entry(12, new RosterCounts(5, 3, 3, 1)),
                Map.entry(13, new RosterCounts(6, 3, 3, 1)),
                Map.entry(14, new RosterCounts(7, 3, 3, 1)),
                Map.entry(15, new RosterCounts(8, 3, 3, 1))),
            Set.of(
                "washerwoman", "librarian", "investigator", "chef", "empath", "fortune_teller",
                "undertaker", "monk", "ravenkeeper", "soldier", "mayor", "advocate", "butler",
                "drunk", "recluse", "saint", "moonchild", "poisoner", "spy", "scarlet_woman", "baron", "godfather",
                "harridan", "imp", "greater_imp")
        ));
    }
}
