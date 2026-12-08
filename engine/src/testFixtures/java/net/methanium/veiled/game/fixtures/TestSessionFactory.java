package net.methanium.veiled.game.fixtures;

import net.methanium.veiled.game.participant.player.PlayerTestAccess;
import net.methanium.veiled.game.history.life.ExecutionRecord;
import net.methanium.veiled.game.history.role.RoleSnapshot;

import net.methanium.veiled.game.content.*;
import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.content.ContentCatalog;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchId;
import net.methanium.veiled.game.session.state.SessionTestAccess;


import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import net.methanium.veiled.config.model.GameConfig;
import net.methanium.veiled.config.model.GameConfigBuilder;
import net.methanium.veiled.config.model.GameConfigs;
import net.methanium.veiled.game.content.role.roster.model.RoleRoster;
import net.methanium.veiled.game.content.role.roster.model.RosterCounts;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.game.session.contract.MatchMap;
import net.methanium.veiled.game.mechanics.meeting.HandStateService;
import net.methanium.veiled.game.participant.player.GamePlayer;

public final class TestSessionFactory {
    // Movement assignments require a target; match maps always declare a day spawn.
    private static final PositionRegion DAY_SPAWN = new PositionRegion(0, 0, 0, 0, 0, 1);

    public static ContentCatalog initializeCoreContent() {
        net.methanium.veiled.game.mechanics.ability.definition.AbilityRegistry.initialize();
        net.methanium.veiled.game.content.core.CoreAbilities.initialize();
        net.methanium.veiled.game.content.role.definition.RoleRegistry.initialize();
        net.methanium.veiled.game.content.core.CoreRoles.initialize();
        return ContentCatalog.fromRegistries();
    }
    public static ContentCatalog catalogWithPresets() {
        net.methanium.veiled.game.mechanics.ability.definition.AbilityRegistry.initialize();
        net.methanium.veiled.game.content.role.definition.RoleRegistry.initialize();
        net.methanium.veiled.config.presets.PresetRegistry.initialize();
        return ContentCatalog.fromRegistries();
    }

    public static ContentCatalog withRuleContributions(ContentCatalog content,
            net.methanium.veiled.game.content.ContentRuleContributions rules) {
        return new ContentCatalog(content.roles(), content.abilities(), content.presets(), content.winBlockers(),
            content.winEvidence(), content.publicLethalDeclarations(), content.acquisitionPolicies(), content.lifecycle(),
            content.lethalProductionContract(), rules);
    }

    public static List<net.methanium.veiled.map.model.position.PlayerSlot> playerSlots(int count) {
        return java.util.stream.IntStream.range(0, count).mapToObj(index ->
            new net.methanium.veiled.map.model.position.PlayerSlot(new PositionRegion(index, 0, 0, 0, 0, 1),
                new PositionRegion(index, 0, 0, 0, 0, 1))).toList();
    }

    private TestSessionFactory() {}

    public static void applyStatus(GameSession session, net.methanium.veiled.game.mechanics.action.effect.status.StatusApplication application) {
        UUID actor = application.source() == null ? application.target() : application.source();
        session.statuses().apply(application, new net.methanium.veiled.game.mechanics.action.resolution.EffectProvenance(
            actor, UUID.randomUUID(), application.status().id()));
    }

    public static Set<String> allRoleIds() {
        return withoutNextRoles(net.methanium.veiled.game.content.role.definition.RoleRegistry.all().stream()
            .map(net.methanium.veiled.game.content.role.definition.RoleDefinition::id)
            .collect(java.util.stream.Collectors.toUnmodifiableSet()));
    }

    public static GameSession minimalLegacyPromptSession() {
        var content = legacyCoreContent();
        List<UUID> ids = List.of(UUID.randomUUID(), UUID.randomUUID());
        var counts = new RosterCounts(2, 0, 0, 0);
        var rosterConfiguration = new net.methanium.veiled.game.content.role.roster.model.RosterConfiguration(counts, allRoleIds());
        var roster = new RoleRoster(Map.of(), List.of(), counts);
        var map = testMap();
        return create(MatchId.create(), fastConfig().build(), rosterConfiguration, ids, map, roster,
            net.methanium.veiled.game.content.setup.MatchSetupPlan.empty(), 0L, content);
    }

    public static GameSession create(int count) {
        return create(count, 1);
    }

    public static GameSession createForNightTest(int count) {
        return create(count, 5);
    }

    public static GameSession createNightSelection(int count) {
        var session = createForNightTest(count);
        net.methanium.veiled.game.content.role.definition.RoleRegistry.initialize();
        for (var player : session.players()) PlayerTestAccess.setRole(player, new net.methanium.veiled.game.content.role.definition.RoleInstance(
            net.methanium.veiled.game.content.role.definition.RoleRegistry.get("soldier")));
        SessionTestAccess.beginInitialNight(session, 0L);
        return session;
    }

    public static GameSession createLaterNightSelection(int count) {
        var session = createNightSelection(count);
        SessionTestAccess.beginLaterNight(session, 0L);
        return session;
    }

    public static GameSession createConfiguredRoles(String... roleIds) {
        return createConfiguredRoles(testConfig(1), roleIds);
    }

    public static GameSession createConfiguredRoles(GameConfig config, ContentCatalog content, String... roleIds) {
        return createConfiguredRoles(0L, config, Set.of(), content, roleIds);
    }

    public static GameSession createLegacyConfiguredRoles(String... roleIds) {
        return createLegacyConfiguredRoles(0L, testConfig(1), roleIds);
    }

    public static GameSession createLegacyConfiguredRoles(long seed, GameConfig config, String... roleIds) {
        return createConfiguredRoles(seed, config, Set.of(), legacyCoreContent(), roleIds);
    }

    private static ContentCatalog legacyCoreContent() {
        var core = initializeCoreContent();
        return new ContentCatalog(core.roles(), core.abilities(), core.presets(),
            core.winBlockers(), core.winEvidence(), core.publicLethalDeclarations(), core.acquisitionPolicies(),
            core.lifecycle(), net.methanium.veiled.game.content.contract.LethalProductionContract.LEGACY_PERMISSIVE,
            core.ruleContributions());
    }

    public static GameSession createConfiguredRoles(GameConfig config, String... roleIds) {
        return createConfiguredRoles(config, java.util.Set.of(), roleIds);
    }

    public static GameSession createConfiguredRoles(GameConfig config, java.util.Set<String> additionalPossibleRoles,
            String... roleIds) {
        return createConfiguredRoles(0L, config, additionalPossibleRoles, roleIds);
    }

    public static GameSession createConfiguredRoles(long seed, GameConfig config, java.util.Set<String> additionalPossibleRoles,
            String... roleIds) {
        net.methanium.veiled.game.mechanics.ability.definition.AbilityRegistry.initialize();
        net.methanium.veiled.game.content.role.definition.RoleRegistry.initialize();
        return createConfiguredRoles(seed, config, additionalPossibleRoles, ContentCatalog.fromRegistries(), roleIds);
    }

    private static GameSession createConfiguredRoles(long seed, GameConfig config, Set<String> additionalPossibleRoles,
            ContentCatalog content, String... roleIds) {
        List<UUID> ids = java.util.stream.IntStream.range(0, roleIds.length)
            .mapToObj(ignored -> UUID.randomUUID()).toList();
        List<net.methanium.veiled.game.content.role.definition.RoleDefinition> roles = java.util.Arrays.stream(roleIds)
            .map(content::role).toList();
        var counts = new RosterCounts(
            (int) roles.stream().filter(role -> role.archetype() == net.methanium.veiled.game.content.role.definition.RoleArchetype.VILLAGER).count(),
            (int) roles.stream().filter(role -> role.archetype() == net.methanium.veiled.game.content.role.definition.RoleArchetype.BURDENER).count(),
            (int) roles.stream().filter(role -> role.archetype() == net.methanium.veiled.game.content.role.definition.RoleArchetype.ACCOMPLICE).count(),
            (int) roles.stream().filter(role -> role.archetype() == net.methanium.veiled.game.content.role.definition.RoleArchetype.INSTIGATOR).count(),
            (int) roles.stream().filter(role -> role.archetype() == net.methanium.veiled.game.content.role.definition.RoleArchetype.NEUTRAL).count());
        var possibleRoles = new java.util.LinkedHashSet<>(withoutNextRoles(content.roles().keySet()));
        possibleRoles.addAll(java.util.Arrays.asList(roleIds));
        possibleRoles.addAll(additionalPossibleRoles);
        var configuration = new net.methanium.veiled.game.content.role.roster.model.RosterConfiguration(counts, possibleRoles);
        var assignments = new java.util.LinkedHashMap<UUID, net.methanium.veiled.game.content.role.definition.RoleDefinition>();
        for (int index = 0; index < ids.size(); index++) assignments.put(ids.get(index), roles.get(index));
        var roster = new RoleRoster(assignments, roles, counts);
        var map = testMap(roleIds.length);
        GameSession session = create(MatchId.create(), config, configuration, ids, map, roster,
            net.methanium.veiled.game.content.setup.MatchSetupPlan.empty(), seed, content);
        for (int index = 0; index < ids.size(); index++) {
            PlayerTestAccess.setRole(session.player(ids.get(index)), new net.methanium.veiled.game.content.role.definition.RoleInstance(roles.get(index)));
        }
        return session;
    }

    public static GameConfigBuilder fastConfig() {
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
        net.methanium.veiled.game.mechanics.ability.definition.AbilityRegistry.initialize();
        net.methanium.veiled.game.content.role.definition.RoleRegistry.initialize();
        Set<String> rolePool = withoutNextRoles(net.methanium.veiled.game.content.role.definition.RoleRegistry.all().stream()
            .map(net.methanium.veiled.game.content.role.definition.RoleDefinition::id)
            .collect(java.util.stream.Collectors.toUnmodifiableSet()));
        List<UUID> ids = java.util.stream.IntStream.range(0, count)
            .mapToObj(ignored -> UUID.randomUUID())
            .toList();
        var configuration = new net.methanium.veiled.game.content.role.roster.model.RosterConfiguration(
            new RosterCounts(count, 0, 0, 0), rolePool);
        GameConfigBuilder b = fastConfig();
        b.nightMinimumTicks = nightMinimumTicks;
        var config = b.build();
        var roster = new RoleRoster(Map.of(), List.of(), new RosterCounts(count, 0, 0, 0));
        var map = testMap(count);
        return create(MatchId.create(), config, configuration, ids, map, roster);
    }

    private static Set<String> withoutNextRoles(Set<String> roleIds) {
        // Development test roles have no production translations; the journal cannot introduce them.
        return roleIds.stream().filter(id -> !id.startsWith("test_")
                && !net.methanium.veiled.game.content.core.roles.definition.AcquisitionRoleCatalog.IDS.contains(id)
                && !net.methanium.veiled.game.content.core.CoreSelectedRoles.ROLE_IDS.contains(id)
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

    public static MatchMap testMap() {
        return new MatchMap(null, DAY_SPAWN, List.of(), List.of(DAY_SPAWN), null);
    }

    public static MatchMap testMap(int playerCount) {
        return new MatchMap(null, DAY_SPAWN, playerSlots(playerCount), List.of(DAY_SPAWN),
            new PositionRegion(0, 0, 0, 0, 0, playerCount + 2));
    }

    public static GameSession create(MatchId matchId, GameConfig config,
            net.methanium.veiled.game.content.role.roster.model.RosterConfiguration configuration, List<UUID> ids,
            MatchMap map, RoleRoster roster) {
        return create(matchId, config, configuration, ids, map, roster,
            net.methanium.veiled.game.content.setup.MatchSetupPlan.empty(), 0L);
    }

    public static GameSession create(MatchId matchId, GameConfig config,
            net.methanium.veiled.game.content.role.roster.model.RosterConfiguration configuration, List<UUID> ids,
            MatchMap map, RoleRoster roster, net.methanium.veiled.game.content.setup.MatchSetupPlan setupPlan) {
        return create(matchId, config, configuration, ids, map, roster, setupPlan, 0L);
    }

    private static GameSession create(MatchId matchId, GameConfig config,
            net.methanium.veiled.game.content.role.roster.model.RosterConfiguration configuration, List<UUID> ids,
            MatchMap map, RoleRoster roster, net.methanium.veiled.game.content.setup.MatchSetupPlan setupPlan, long seed) {
        return create(matchId, config, configuration, ids, map, roster, setupPlan, seed, ContentCatalog.fromRegistries());
    }

    private static GameSession create(MatchId matchId, GameConfig config,
            net.methanium.veiled.game.content.role.roster.model.RosterConfiguration configuration, List<UUID> ids,
            MatchMap map, RoleRoster roster, net.methanium.veiled.game.content.setup.MatchSetupPlan setupPlan,
            long seed, ContentCatalog content) {
        var players = new java.util.LinkedHashMap<UUID, GamePlayer>();
        for (UUID id : ids) {
            GamePlayer player = new GamePlayer(id, config.deadYesVoteLimit());
            player.setSeatIndex(players.size());
            players.put(id, player);
        }
        return new GameSession(matchId, new EngineTestHost(), config, configuration, map, players, roster,
            seed, new HandStateService(), new TestAuditOutput(), content, setupPlan);
    }
    public static net.methanium.veiled.game.participant.player.GamePlayer playerByRole(GameSession session, String roleId) {
        return session.players().stream().filter(player -> player.role().definition().id().equals(roleId))
            .findFirst().orElseThrow();
    }

    public static long finishNominationVote(GameSession session) {
        session.tick(session.currentTick() + session.meeting().remainingTicks(session.currentTick()));
        long tick = session.meeting().nominationEndTick();
        session.tick(tick);
        for (int index = 0; index < session.players().size(); index++) {
            tick += session.meeting().remainingTicks(tick);
            session.tick(tick);
        }
        return tick;
    }

    public static ExecutionRecord recordSuccessfulExecution(GameSession session, int victim, long batch, long nomination) {
        var player = session.players().get(victim);
        var role = player.role().definition();
        var execution = ExecutionRecord.successful(session.round(), 0, player.id(), new RoleSnapshot(role.id(), player.effectiveTeam(), role.archetype()), batch, nomination);
        session.ledger().execution(session.factContext(), execution);
        return execution;
    }


}
