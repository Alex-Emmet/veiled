package net.methanium.veiled.game;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import net.methanium.veiled.config.ArchetypePreset;
import net.methanium.veiled.config.GameConfig;
import net.methanium.veiled.config.GameConfigs;
import net.methanium.veiled.game.role.RoleRoster;
import net.methanium.veiled.game.role.RosterCounts;
import net.methanium.veiled.map.MapDefinition;
import net.methanium.veiled.map.PositionRegion;
import net.methanium.veiled.debug.MatchAuditStore;
import net.methanium.veiled.server.HandStateService;
import net.methanium.veiled.game.player.GamePlayer;

final class TestSessionFactory {
    private TestSessionFactory() {}

    static GameSession create(int count) {
        return create(count, 1);
    }

    static GameSession createForNightTest(int count) {
        return create(count, 5);
    }

    private static GameSession create(int count, long nightMinimumTicks) {
        net.methanium.veiled.game.ability.AbilityRegistry.initialize();
        net.methanium.veiled.game.role.RoleRegistry.initialize();
        Set<String> rolePool = net.methanium.veiled.game.role.RoleRegistry.all().stream()
            .map(net.methanium.veiled.game.role.RoleDefinition::id)
            .collect(java.util.stream.Collectors.toUnmodifiableSet());
        List<UUID> ids = java.util.stream.IntStream.range(0, count)
            .mapToObj(ignored -> UUID.randomUUID())
            .toList();
        var preset = new ArchetypePreset("test", Map.of(count, new RosterCounts(count, 0, 0, 0)), rolePool);
        var config = new GameConfig(1, 1, 1, 1, 1, 1, 1, 1, nightMinimumTicks,
            1, 1, 1.0, 1, 1, 1, 1, 1, 1, 1, 1);
        var roster = new RoleRoster(Map.of(), List.of(), new RosterCounts(count, 0, 0, 0));
        var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "test", "test", "minecraft:overworld", null, null,
            List.of(), List.of(new PositionRegion(0, 0, 0, 0, 0, 1)), GameConfigs.standard(), 0);
        return create(MatchId.create(), config, preset, ids, map, roster, rolePool);
    }

    static GameSession create(GameConfig config, ArchetypePreset preset, List<UUID> ids,
            MapDefinition map, RoleRoster roster, Set<String> possibleRoleIds) {
        return create(MatchId.create(), config, preset, ids, map, roster, possibleRoleIds);
    }

    static GameSession create(GameConfig config, ArchetypePreset preset, List<UUID> ids,
            MapDefinition map, RoleRoster roster) {
        return create(MatchId.create(), config, preset, ids, map, roster);
    }

    static GameSession create(MatchId matchId, GameConfig config, ArchetypePreset preset, List<UUID> ids,
            MapDefinition map, RoleRoster roster) {
        ContentCatalog content = ContentCatalog.fromRegistries();
        Set<String> rolePool = content.possibleRoleIds(new net.methanium.veiled.config.RosterPreset(
            preset.id(), preset.mode(), preset.countsByPlayerCount(), preset.explicitRoleIds(), preset.minimumStability()));
        var configuration = new net.methanium.veiled.game.role.RosterConfiguration(preset.countsFor(ids.size()), rolePool);
        if (new net.methanium.veiled.game.role.RosterPlanner(content)
                .publicScenarios(configuration, ids.size()).isEmpty()) {
            rolePool = content.allRoles().stream().map(net.methanium.veiled.game.role.RoleDefinition::id)
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
        }
        return create(matchId, config, preset, ids, map, roster, rolePool);
    }

    static GameSession create(MatchId matchId, GameConfig config, ArchetypePreset preset, List<UUID> ids,
            MapDefinition map, RoleRoster roster, Set<String> possibleRoleIds) {
        var players = new java.util.LinkedHashMap<UUID, GamePlayer>();
        for (UUID id : ids) players.put(id, new GamePlayer(id, config.deadYesVoteLimit()));
        return new GameSession(matchId, new FakeMatchHost(), config,
            new net.methanium.veiled.game.role.RosterConfiguration(preset.countsFor(ids.size()), possibleRoleIds), map, players, roster,
            0L, new HandStateService(), new net.methanium.veiled.debug.InMemoryMatchAuditStore(),
            ContentCatalog.fromRegistries());
    }
}
