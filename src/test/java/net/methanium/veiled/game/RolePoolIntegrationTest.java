package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import net.methanium.veiled.config.ArchetypePreset;
import net.methanium.veiled.config.GameConfig;
import net.methanium.veiled.debug.MatchAuditStore;
import net.methanium.veiled.game.information.InformationDomains;
import net.methanium.veiled.game.information.InformationValueType;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.game.role.RoleInstance;
import net.methanium.veiled.game.ability.AbilityInstance;
import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.game.ability.AbilityTargetValidator;
import net.methanium.veiled.game.ability.TargetInputKind;
import net.methanium.veiled.game.ability.TargetSpec;
import net.methanium.veiled.game.ability.TargetSpecContext;
import net.methanium.veiled.game.role.RoleRoster;
import net.methanium.veiled.game.role.RosterCounts;
import net.methanium.veiled.game.role.RoleRegistry;
import net.methanium.veiled.game.information.ObservationType;
import net.methanium.veiled.network.RoleGuideProjector;
import net.methanium.veiled.network.view.RoleGuideCategory;
import net.methanium.veiled.map.MapDefinition;
import net.methanium.veiled.map.PositionRegion;
import net.methanium.veiled.server.HandStateService;

class RolePoolIntegrationTest {
    private static final Set<String> POOL = Set.of("washerwoman", "librarian", "investigator", "chef", "empath",
        "ravenkeeper", "butler", "drunk", "poisoner", "spy", "imp");

    @BeforeAll
    static void initializeContent() {
        net.methanium.veiled.game.ability.AbilityRegistry.initialize();
        net.methanium.veiled.game.role.RoleRegistry.initialize();
    }

    @Test
    void excludedInstalledRoleStaysOutsideEffectivePoolAcrossSystems() {
        GameSession session = sessionWithPool(POOL);
        GamePlayer viewer = session.players().getFirst();
        viewer.setRole(new RoleInstance(session.content().role("chef")));

        assertFalse(session.possibleRoleIds().contains("monk"));
        assertEquals("monk", session.content().role("monk").id());

        var monk = RoleGuideProjector.project(session, viewer, "chef").stream()
            .filter(entry -> entry.role().id().equals("monk")).findFirst().orElseThrow();
        assertEquals(RoleGuideCategory.EXISTING, monk.category());
        assertFalse(monk.guessable());

        GamePlayer gambler = session.players().get(2);
        gambler.setRole(new RoleInstance(session.content().role("gambler")));
        var guessAbility = new AbilityInstance(session.content().ability("gambler_guess"));
        gambler.abilities().add(guessAbility);
        TargetSpec spec = guessAbility.definition().effectiveTargetSpec(
            new TargetSpecContext(session, gambler, guessAbility));
        assertEquals(TargetInputKind.PLAYER_ROLE_GUESS, spec.kind());
        GamePlayer target = session.players().get(3);
        assertFalse(AbilityTargetValidator.valid(session, gambler, guessAbility, spec,
            new AbilityTarget.PlayerRoleGuessTarget(target.id(), "monk")));
        assertTrue(AbilityTargetValidator.valid(session, gambler, guessAbility, spec,
            new AbilityTarget.PlayerRoleGuessTarget(target.id(), "chef")));

        var information = InformationDomains.anyPublicRole().candidates(session, null);
        assertTrue(information.stream().noneMatch(value -> value.type() == InformationValueType.ROLE
            && "monk".equals(value.roleId())));

        var claims = session.roleKnowledge().randomSafeClaimRoles(1, session.random());
        assertTrue(claims.stream().allMatch(role -> session.possibleRoleIds().contains(role.id())));
        assertTrue(claims.stream().noneMatch(role -> role.id().equals("monk")));

        GamePlayer drunk = session.players().get(1);
        var drunkDefinition = session.content().role("drunk");
        var drunkRole = new RoleInstance(drunkDefinition);
        drunk.setRole(drunkRole);
        drunkDefinition.setupHook().initialSetup(session, drunk, drunkRole);
        assertTrue(session.possibleRoleIds().contains(drunkRole.apparentDefinition().id()));
        assertFalse(drunkRole.apparentDefinition().id().equals("monk"));
    }

    @Test
    void drunkApparentIdentityCanAlsoBeInstigatorSafeClaim() {
        Set<String> pool = Set.of("washerwoman", "chef", "drunk", "butler", "poisoner", "imp", "monk");
        var counts = new RosterCounts(2, 1, 1, 1);
        List<UUID> ids = java.util.stream.IntStream.range(0, 5).mapToObj(ignored -> UUID.randomUUID()).toList();
        List<net.methanium.veiled.game.role.RoleDefinition> selected = List.of(
            RoleRegistry.get("washerwoman"), RoleRegistry.get("chef"), RoleRegistry.get("drunk"),
            RoleRegistry.get("poisoner"), RoleRegistry.get("imp"));
        Map<UUID, net.methanium.veiled.game.role.RoleDefinition> assignments = new LinkedHashMap<>();
        for (int index = 0; index < ids.size(); index++) assignments.put(ids.get(index), selected.get(index));
        var preset = new ArchetypePreset("claim-overlap-runtime", Map.of(5, counts), pool);
        var config = new GameConfig(1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1.0, 1, 1, 1, 1, 1, 1, 1, 1);
        var players = new LinkedHashMap<UUID, GamePlayer>();
        ids.forEach(id -> players.put(id, new GamePlayer(id, 1)));
        var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "claim-overlap", "Claim overlap",
            "minecraft:overworld", null, null,
            java.util.stream.IntStream.range(0, 5).mapToObj(index ->
                new net.methanium.veiled.map.PlayerSlot(new PositionRegion(index, 0, 0, 0, 0, 1),
                    new PositionRegion(index, 0, 0, 0, 0, 1))).toList(),
            List.of(new PositionRegion(0, 0, 0, 0, 0, 1)), net.methanium.veiled.config.GameConfigs.standard(), 1);
        var roster = new RoleRoster(assignments, selected, counts);
        GameSession session = new GameSession(MatchId.create(), new FakeMatchHost(), config, preset, map, players,
            roster, 0L, new HandStateService(), MatchAuditStore.defaultStore(), ContentCatalog.fromRegistries(), pool);

        session.start();

        GamePlayer drunk = session.players().stream().filter(player -> player.role().definition().id().equals("drunk"))
            .findFirst().orElseThrow();
        assertEquals("monk", drunk.role().apparentDefinition().id());
        GamePlayer imp = session.players().stream().filter(player -> player.role().definition().id().equals("imp"))
            .findFirst().orElseThrow();
        assertTrue(imp.knowledge().entries().stream().filter(entry -> entry.type() == ObservationType.ROLE_ABSENT)
            .anyMatch(entry -> entry.value().roleId().equals("monk")));
    }

    private static GameSession sessionWithPool(Set<String> pool) {
        var counts = new RosterCounts(3, 1, 0, 1);
        var preset = new ArchetypePreset("role-pool-integration", Map.of(5, counts),
            Set.of("washerwoman", "librarian", "investigator", "chef", "empath", "monk", "ravenkeeper",
                "butler", "drunk", "poisoner", "spy", "imp"));
        var config = new GameConfig(1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1.0, 1, 1, 1, 1, 1, 1, 1, 1);
        List<UUID> ids = java.util.stream.IntStream.range(0, 5).mapToObj(ignored -> UUID.randomUUID()).toList();
        Map<UUID, GamePlayer> players = new LinkedHashMap<>();
        ids.forEach(id -> players.put(id, new GamePlayer(id, 1)));
        var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "integration", "Integration", "minecraft:overworld",
            null, null, List.of(), List.of(new PositionRegion(0, 0, 0, 0, 0, 1)),
            net.methanium.veiled.config.GameConfigs.standard(), 1);
        return new GameSession(MatchId.create(), new FakeMatchHost(), config, preset, map, players,
            new RoleRoster(Map.of(), List.of(), counts), 0L, new HandStateService(),
            MatchAuditStore.defaultStore(), ContentCatalog.fromRegistries(), pool);
    }
}
