package net.methanium.veiled.game;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import net.methanium.veiled.config.GameConfig;
import net.methanium.veiled.config.GameConfigBuilder;
import net.methanium.veiled.config.GameConfigs;
import net.methanium.veiled.game.role.RoleRoster;
import net.methanium.veiled.game.role.RosterCounts;
import net.methanium.veiled.map.MapDefinition;
import net.methanium.veiled.map.PositionRegion;
import net.methanium.veiled.debug.MatchAuditStore;
import net.methanium.veiled.server.HandStateService;
import net.methanium.veiled.game.player.GamePlayer;

public final class TestSessionFactory {
    private TestSessionFactory() {}

    static void applyStatus(GameSession session, net.methanium.veiled.game.action.StatusApplication application) {
        UUID actor = application.source() == null ? application.target() : application.source();
        session.statuses().apply(application, new net.methanium.veiled.game.action.EffectProvenance(
            actor, UUID.randomUUID(), application.status().id()));
    }

    static Set<String> allRoleIds() {
        return withoutNextRoles(net.methanium.veiled.game.role.RoleRegistry.all().stream()
            .map(net.methanium.veiled.game.role.RoleDefinition::id)
            .collect(java.util.stream.Collectors.toUnmodifiableSet()));
    }

    static GameSession create(int count) {
        return create(count, 1);
    }

    static GameSession createForNightTest(int count) {
        return create(count, 5);
    }

    public static GameSession createNightSelection(int count) {
        var session = createForNightTest(count);
        net.methanium.veiled.game.role.RoleRegistry.initialize();
        for (var player : session.players()) player.setRole(new net.methanium.veiled.game.role.RoleInstance(
            net.methanium.veiled.game.role.RoleRegistry.get("soldier")));
        session.beginInitialNightForTesting(0L);
        return session;
    }

    public static GameSession createLaterNightSelection(int count) {
        var session = createNightSelection(count);
        session.beginLaterNightForTesting(0L);
        return session;
    }

    static GameSession createConfiguredRoles(String... roleIds) {
        return createConfiguredRoles(testConfig(1), roleIds);
    }

    static GameSession createConfiguredRoles(GameConfig config, String... roleIds) {
        return createConfiguredRoles(config, java.util.Set.of(), roleIds);
    }

    static GameSession createConfiguredRoles(GameConfig config, java.util.Set<String> additionalPossibleRoles,
            String... roleIds) {
        return createConfiguredRoles(0L, config, additionalPossibleRoles, roleIds);
    }

    static GameSession createConfiguredRoles(long seed, GameConfig config, java.util.Set<String> additionalPossibleRoles,
            String... roleIds) {
        net.methanium.veiled.game.ability.AbilityRegistry.initialize();
        net.methanium.veiled.game.role.RoleRegistry.initialize();
        ContentCatalog content = ContentCatalog.fromRegistries();
        List<UUID> ids = java.util.stream.IntStream.range(0, roleIds.length)
            .mapToObj(ignored -> UUID.randomUUID()).toList();
        List<net.methanium.veiled.game.role.RoleDefinition> roles = java.util.Arrays.stream(roleIds)
            .map(content::role).toList();
        var counts = new RosterCounts(
            (int) roles.stream().filter(role -> role.archetype() == net.methanium.veiled.game.role.RoleArchetype.VILLAGER).count(),
            (int) roles.stream().filter(role -> role.archetype() == net.methanium.veiled.game.role.RoleArchetype.BURDENER).count(),
            (int) roles.stream().filter(role -> role.archetype() == net.methanium.veiled.game.role.RoleArchetype.ACCOMPLICE).count(),
            (int) roles.stream().filter(role -> role.archetype() == net.methanium.veiled.game.role.RoleArchetype.INSTIGATOR).count(),
            (int) roles.stream().filter(role -> role.archetype() == net.methanium.veiled.game.role.RoleArchetype.NEUTRAL).count());
        var possibleRoles = new java.util.LinkedHashSet<>(withoutNextRoles(content.roles().keySet()));
        possibleRoles.addAll(java.util.Arrays.asList(roleIds));
        possibleRoles.addAll(additionalPossibleRoles);
        var configuration = new net.methanium.veiled.game.role.RosterConfiguration(counts, possibleRoles);
        var assignments = new java.util.LinkedHashMap<UUID, net.methanium.veiled.game.role.RoleDefinition>();
        for (int index = 0; index < ids.size(); index++) assignments.put(ids.get(index), roles.get(index));
        var roster = new RoleRoster(assignments, roles, counts);
        var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "configured-test", "Configured test",
            "minecraft:overworld", null, null,
            java.util.stream.IntStream.range(0, roleIds.length).mapToObj(index ->
                new net.methanium.veiled.map.PlayerSlot(new PositionRegion(index, 0, 0, 0, 0, 1),
                    new PositionRegion(index, 0, 0, 0, 0, 1))).toList(),
            List.of(new PositionRegion(0, 0, 0, 0, 0, 1)), GameConfigs.standard(), 0,
            new PositionRegion(0, 0, 0, 0, 0, roleIds.length + 2));
        GameSession session = create(MatchId.create(), config, configuration, ids, map, roster,
            net.methanium.veiled.game.setup.MatchSetupPlan.empty(), seed);
        for (int index = 0; index < ids.size(); index++) {
            session.player(ids.get(index)).setRole(new net.methanium.veiled.game.role.RoleInstance(roles.get(index)));
        }
        return session;
    }

    static GameConfigBuilder fastConfig() {
        GameConfigBuilder b = GameConfigBuilder.from(GameConfigs.standard());
        b.morningTicks = 1;
        b.freeDayTicks = 1;
        b.meetingPositioningTicks = 1;
        b.meetingTicks = 1;
        b.postNominationMinimumTicks = 1;
        b.nominationReturnToSeatsTicks = 1;
        b.voterTurnMinTicks = 1;
        b.voterTurnMaxTicks = 1;
        b.voterTurnStepTicks = 1;
        b.returnHomeTicks = 1;
        b.nightMinimumTicks = 1;
        b.gameEndTicks = 1;
        b.nominationDelayTicks = 1;
        b.executionPositioningTicks = 1;
        b.executionIntervalTicks = 1;
        b.triggeredPromptTimeoutTicks = 1;
        b.eventSplashTicks = 1;
        return b;
    }

    private static GameSession create(int count, long nightMinimumTicks) {
        net.methanium.veiled.game.ability.AbilityRegistry.initialize();
        net.methanium.veiled.game.role.RoleRegistry.initialize();
        Set<String> rolePool = withoutNextRoles(net.methanium.veiled.game.role.RoleRegistry.all().stream()
            .map(net.methanium.veiled.game.role.RoleDefinition::id)
            .collect(java.util.stream.Collectors.toUnmodifiableSet()));
        List<UUID> ids = java.util.stream.IntStream.range(0, count)
            .mapToObj(ignored -> UUID.randomUUID())
            .toList();
        var configuration = new net.methanium.veiled.game.role.RosterConfiguration(
            new RosterCounts(count, 0, 0, 0), rolePool);
        GameConfigBuilder b = fastConfig();
        b.nightMinimumTicks = nightMinimumTicks;
        var config = b.build();
        var roster = new RoleRoster(Map.of(), List.of(), new RosterCounts(count, 0, 0, 0));
        var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "test", "test", "minecraft:overworld", null, null,
            java.util.stream.IntStream.range(0, count).mapToObj(index ->
                new net.methanium.veiled.map.PlayerSlot(new PositionRegion(index, 0, 0, 0, 0, 1),
                    new PositionRegion(index, 0, 0, 0, 0, 1))).toList(),
            List.of(new PositionRegion(0, 0, 0, 0, 0, 1)), GameConfigs.standard(), 0,
            new PositionRegion(0, 0, 0, 0, 0, count + 2));
        return create(MatchId.create(), config, configuration, ids, map, roster);
    }

    private static Set<String> withoutNextRoles(Set<String> roleIds) {
        // Development test roles have no production translations; the journal cannot introduce them.
        return roleIds.stream().filter(id -> !id.startsWith("test_")
                && !net.methanium.veiled.game.core.CoreProposedRoles.ROLE_IDS.contains(id)
                && !net.methanium.veiled.game.core.CoreSelectedRoles.ROLE_IDS.contains(id)
                && !Set.of("hitman", "hunter", "devourer", "scythe", "plaguebearer",
                    "martyr", "demagogue", "provocateur", "prosecutor", "turncoat", "heretic",
                    "auditor", "apothecary", "infiltrator", "headsman",
                    "healer", "suicide_bomber", "trap_maker", "floh").contains(id))
            .collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    private static GameConfig testConfig(long nightMinimumTicks) {
        GameConfigBuilder b = fastConfig();
        b.nightMinimumTicks = nightMinimumTicks;
        return b.build();
    }

    private static MapDefinition testMap() {
        return new MapDefinition(MapDefinition.CURRENT_SCHEMA, "test", "test", "minecraft:overworld", null, null,
            List.of(), List.of(new PositionRegion(0, 0, 0, 0, 0, 1)), GameConfigs.standard(), 0);
    }

    static MapDefinition testMap(int playerCount) {
        return new MapDefinition(MapDefinition.CURRENT_SCHEMA, "test", "test", "minecraft:overworld", null, null,
            java.util.stream.IntStream.range(0, playerCount).mapToObj(index -> new net.methanium.veiled.map.PlayerSlot(
                new PositionRegion(index, 0, 0, 0, 0, 1), new PositionRegion(index, 0, 0, 0, 0, 1))).toList(),
            List.of(new PositionRegion(0, 0, 0, 0, 0, 1)), GameConfigs.standard(), 0,
            new PositionRegion(0, 0, 0, 0, 0, playerCount + 2));
    }

    static GameSession create(MatchId matchId, GameConfig config,
            net.methanium.veiled.game.role.RosterConfiguration configuration, List<UUID> ids,
            MapDefinition map, RoleRoster roster) {
        return create(matchId, config, configuration, ids, map, roster,
            net.methanium.veiled.game.setup.MatchSetupPlan.empty());
    }

    static GameSession create(MatchId matchId, GameConfig config,
            net.methanium.veiled.game.role.RosterConfiguration configuration, List<UUID> ids,
            MapDefinition map, RoleRoster roster, net.methanium.veiled.game.setup.MatchSetupPlan setupPlan) {
        return create(matchId, config, configuration, ids, map, roster, setupPlan, 0L);
    }

    private static GameSession create(MatchId matchId, GameConfig config,
            net.methanium.veiled.game.role.RosterConfiguration configuration, List<UUID> ids,
            MapDefinition map, RoleRoster roster, net.methanium.veiled.game.setup.MatchSetupPlan setupPlan, long seed) {
        var players = new java.util.LinkedHashMap<UUID, GamePlayer>();
        for (UUID id : ids) {
            GamePlayer player = new GamePlayer(id, config.deadYesVoteLimit());
            player.setSeatIndex(players.size());
            players.put(id, player);
        }
        return new GameSession(matchId, new FakeMatchHost(), config, configuration, map, players, roster,
            seed, new HandStateService(), new net.methanium.veiled.debug.InMemoryMatchAuditStore(),
            ContentCatalog.fromRegistries(), setupPlan);
    }
}
