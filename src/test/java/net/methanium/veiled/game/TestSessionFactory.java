package net.methanium.veiled.game;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import net.methanium.veiled.config.ArchetypePreset;
import net.methanium.veiled.config.GameConfig;
import net.methanium.veiled.config.WaitingConfig;
import net.methanium.veiled.game.role.RoleRoster;
import net.methanium.veiled.game.role.RosterCounts;
import net.methanium.veiled.map.MapDefinition;
import net.methanium.veiled.map.PositionRegion;
import net.methanium.veiled.map.ExistingLevelWorldManager;
import net.methanium.veiled.debug.MatchAuditStore;
import net.methanium.veiled.server.GameSessionFactory;
import net.methanium.veiled.server.HandStateService;

final class TestSessionFactory {
    private TestSessionFactory() {}

    static GameSession create(int count) {
        List<UUID> ids = java.util.stream.IntStream.range(0, count)
            .mapToObj(ignored -> UUID.randomUUID())
            .toList();
        var preset = new ArchetypePreset("test", Map.of(count, new RosterCounts(count, 0, 0, 0)), Set.of());
        var config = new GameConfig(1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1,
            1.0, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1);
        var roster = new RoleRoster(Map.of(), List.of(), new RosterCounts(count, 0, 0, 0));
        var map = new MapDefinition(1, "test", "test", "minecraft:overworld", null, null, null,
            List.of(), List.of(new PositionRegion(0, 0, 0, 0, 0, 1)), 0);
        return create(new WaitingConfig(null, "test", config), preset, ids, map, roster);
    }

    static GameSession create(WaitingConfig waiting, ArchetypePreset preset, List<UUID> ids,
            MapDefinition map, RoleRoster roster) {
        return new GameSessionFactory(null, new HandStateService(), new ExistingLevelWorldManager(null),
            MatchAuditStore.defaultStore()).create(waiting, preset, ids, map, roster, 0L);
    }
}
