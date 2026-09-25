package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import net.methanium.veiled.config.ArchetypePreset;
import net.methanium.veiled.config.PresetRegistry;
import net.methanium.veiled.game.ability.AbilityRegistry;
import net.methanium.veiled.game.development.DevelopmentAbilities;
import net.methanium.veiled.game.development.DevelopmentRoles;
import net.methanium.veiled.game.role.RoleRegistry;
import net.methanium.veiled.game.role.RosterCounts;
import net.methanium.veiled.game.role.RosterAllocator;

class RosterAllocatorTest {
    @BeforeEach
    void setup() {
        AbilityRegistry.initialize();
        DevelopmentAbilities.initialize();
        RoleRegistry.initialize();
        DevelopmentRoles.initialize();
        PresetRegistry.initialize();
    }

    @Test
    void baronAddsTwoBurdeners() {
        ArchetypePreset preset = testPreset();
        int count = 8;

        var publicCounts = preset.countsFor(count);
        var roster = new RosterAllocator().allocate(
            players(count),
            preset,
            List.of(RoleRegistry.get("baron")),
            new Random(3)
        );

        assertEquals(publicCounts.burdeners() + 2, roster.actualCounts().burdeners());
        assertEquals(publicCounts.villagers() - 2, roster.actualCounts().villagers());
    }

    @Test
    void godfatherAddsOneBurdener() {
        ArchetypePreset preset = new ArchetypePreset("test", Map.of(
            8, new RosterCounts(3, 2, 2, 1),
            9, new RosterCounts(4, 2, 2, 1)
        ), RoleRegistry.all().stream().filter(role -> !role.id().equals("baron"))
            .map(role -> role.id()).collect(java.util.stream.Collectors.toSet()));
        int count = 8;

        var publicCounts = preset.countsFor(count);
        var roster = new RosterAllocator().allocate(
            players(count),
            preset,
            List.of(RoleRegistry.get("godfather")),
            new Random(2)
        );

        assertEquals(publicCounts.burdeners() + 1, roster.actualCounts().burdeners());
        assertEquals(publicCounts.villagers() - 1, roster.actualCounts().villagers());
    }

    @Test
    void baronAndGodfatherReconcileTogether() {
        ArchetypePreset preset = testPreset();
        int count = 8;

        var publicCounts = preset.countsFor(count);
        var roster = new RosterAllocator().allocate(
            players(count),
            preset,
            List.of(RoleRegistry.get("baron"), RoleRegistry.get("godfather")),
            new Random(3)
        );

        assertEquals(count, roster.assignments().size());
        assertEquals(publicCounts.burdeners() + 3, roster.actualCounts().burdeners());
        assertEquals(publicCounts.villagers() - 3, roster.actualCounts().villagers());
        assertEquals(
            roster.selectedRoles().size(),
            roster.selectedRoles().stream().map(value -> value.id()).distinct().count()
        );
    }

    @Test
    void everyPresetSizeAllocatesAcrossSeeds() {
        for (ArchetypePreset preset : PresetRegistry.all()) {
            for (int count : preset.countsByPlayerCount().keySet()) {
                for (int seed = 0; seed < 100; seed++) {
                    int currentSeed = seed;
                    assertDoesNotThrow(
                        () -> new RosterAllocator().allocate(
                            players(count), preset, List.of(), new Random(currentSeed)
                        ),
                        preset.id() + " " + count + " players seed " + seed
                    );
                }
            }
        }
    }

    @Test
    void allocatorNeverUsesRoleOutsideEffectivePool() {
        ArchetypePreset preset = testPreset();
        var pool = RoleRegistry.all().stream().map(role -> role.id())
            .filter(id -> !id.equals("monk"))
            .collect(java.util.stream.Collectors.toSet());

        var roster = new RosterAllocator().allocate(players(8), preset, pool, List.of(), new Random(1));

        assertFalse(roster.selectedRoles().stream().anyMatch(role -> role.id().equals("monk")));
    }

    private static List<UUID> players(int count) {
        return IntStream.range(0, count)
            .mapToObj(ignored -> UUID.randomUUID())
            .toList();
    }

    private static ArchetypePreset testPreset() {
        return new ArchetypePreset("test", Map.of(
            8, new RosterCounts(3, 2, 2, 1),
            9, new RosterCounts(4, 2, 2, 1)
        ), RoleRegistry.all().stream().map(role -> role.id()).collect(java.util.stream.Collectors.toSet()));
    }
}
