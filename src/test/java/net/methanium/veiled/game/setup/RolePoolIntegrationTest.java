package net.methanium.veiled.game.setup;

import net.methanium.veiled.game.participant.player.PlayerTestAccess;
import net.methanium.veiled.game.knowledge.information.domain.*;
import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.content.*;
import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.content.ContentCatalog;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchId;
import net.methanium.veiled.game.fixtures.FakeMatchHost;
import net.methanium.veiled.game.fixtures.TestSessionFactory;

import net.methanium.veiled.server.match.*;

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

import net.methanium.veiled.debug.InMemoryMatchAuditStore;
import net.methanium.veiled.game.knowledge.information.domain.InformationDomains;
import net.methanium.veiled.game.knowledge.information.value.InformationValueType;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.content.role.definition.RoleInstance;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTargetValidator;
import net.methanium.veiled.game.mechanics.ability.target.TargetInputKind;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpecContext;
import net.methanium.veiled.game.content.role.roster.model.RoleRoster;
import net.methanium.veiled.game.content.role.roster.model.RosterCounts;
import net.methanium.veiled.game.content.role.definition.RoleRegistry;
import net.methanium.veiled.network.projection.reference.BookReferenceProjector;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.game.mechanics.meeting.HandStateService;

class RolePoolIntegrationTest {
    private static final Set<String> POOL = Set.of("washerwoman", "librarian", "investigator", "chef", "empath",
        "ravenkeeper", "butler", "drunk", "poisoner", "spy", "imp");

    @BeforeAll
    static void initializeContent() {
        net.methanium.veiled.game.mechanics.ability.definition.AbilityRegistry.initialize();
        net.methanium.veiled.game.content.role.definition.RoleRegistry.initialize();
    }

    @Test
    void excludedInstalledRoleStaysOutsideEffectivePoolAcrossSystems() {
        GameSession session = sessionWithPool(POOL);
        GamePlayer viewer = session.players().getFirst();
        PlayerTestAccess.setRole(viewer, new RoleInstance(session.content().role("chef")));

        assertFalse(session.possibleRoleIds().contains("monk"));
        assertEquals("monk", session.content().role("monk").id());

        var reference = BookReferenceProjector.project(0, session.content(), session.rosterConfiguration());
        assertTrue(reference.roles().stream().anyMatch(role -> role.id().equals("monk")));
        assertFalse(reference.availableRoleIds().contains("monk"));

        GamePlayer gambler = session.players().get(2);
        PlayerTestAccess.setRole(gambler, new RoleInstance(session.content().role("gambler")));
        var guessAbility = new AbilityInstance(session.content().ability("gambler_guess"));
        PlayerTestAccess.addAbility(gambler, guessAbility);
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
        PlayerTestAccess.setRole(drunk, drunkRole);
        drunkRole.setApparentDefinition(session.absentGoodRoles().transformedAppearance(
            drunk.id(), drunkDefinition, drunk.roleGeneration()));
        assertTrue(session.possibleRoleIds().contains(drunkRole.apparentDefinition().id()));
        assertFalse(drunkRole.apparentDefinition().id().equals("monk"));
    }

    @Test
    void reachableLunaticIsNamedInTheBookAndAcceptedAsAGuess() {
        var pool = new java.util.HashSet<>(POOL);
        pool.add("snake_charmer");
        var session = sessionWithPool(pool);
        var reference = BookReferenceProjector.project(0, session.content(), session.rosterConfiguration());
        assertTrue(reference.availableRoleIds().contains("lunatic"));
        assertFalse(reference.guaranteedRoleIds().contains("lunatic"));
        assertFalse(session.possibleRoleIds().contains("lunatic"));

        var gambler = session.players().getFirst();
        PlayerTestAccess.setRole(gambler, new RoleInstance(session.content().role("gambler")));
        var ability = new AbilityInstance(session.content().ability("gambler_guess"));
        var spec = ability.definition().effectiveTargetSpec(new TargetSpecContext(session, gambler, ability));
        var target = session.players().get(1);
        var reachable = new AbilityTarget.PlayerRoleGuessTarget(target.id(), "lunatic");
        var unreachable = new AbilityTarget.PlayerRoleGuessTarget(target.id(), "monk");
        assertTrue(AbilityTargetValidator.valid(session, gambler, ability, spec, reachable));
        assertFalse(AbilityTargetValidator.valid(session, gambler, ability, spec, unreachable));
        assertFalse(AbilityTargetValidator.valid(session, gambler, ability, spec.withAllowedRoles(Set.of("chef")), reachable));
    }

    @Test
    void publicDomainDoesNotDependOnHiddenSelectedRoster() {
        var pool = new java.util.HashSet<>(POOL);
        pool.add("snake_charmer");
        var first = sessionWithPool(pool, List.of("chef", "empath", "washerwoman", "butler", "imp"));
        var second = sessionWithPool(pool, List.of("snake_charmer", "librarian", "investigator", "drunk", "imp"));

        assertFalse(first.roster().containsRole("snake_charmer"));
        assertTrue(second.roster().containsRole("snake_charmer"));
        assertEquals(first.publicRoleDomain().orderedIds(), second.publicRoleDomain().orderedIds());
        assertTrue(first.publicRoleDomain().membership().contains("lunatic"));
    }

    @Test
    void drunkApparentIdentityIsReservedFromSafeClaims() {
        Set<String> pool = Set.of("washerwoman", "chef", "drunk", "snitch", "butler", "poisoner", "imp", "monk", "empath", "soldier", "slayer");
        var counts = new RosterCounts(2, 2, 1, 1);
        List<UUID> ids = java.util.stream.IntStream.range(0, 6).mapToObj(ignored -> UUID.randomUUID()).toList();
        List<net.methanium.veiled.game.content.role.definition.RoleDefinition> selected = List.of(
            RoleRegistry.get("washerwoman"), RoleRegistry.get("chef"), RoleRegistry.get("drunk"),
            RoleRegistry.get("poisoner"), RoleRegistry.get("imp"), RoleRegistry.get("snitch"));
        Map<UUID, net.methanium.veiled.game.content.role.definition.RoleDefinition> assignments = new LinkedHashMap<>();
        for (int index = 0; index < ids.size(); index++) assignments.put(ids.get(index), selected.get(index));
        var configuration = new net.methanium.veiled.game.content.role.roster.model.RosterConfiguration(counts, pool);
        var config = TestSessionFactory.fastConfig().build();
        var players = new LinkedHashMap<UUID, GamePlayer>();
        ids.forEach(id -> players.put(id, new GamePlayer(id, 1)));
        var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "claim-overlap", "Claim overlap",
            "minecraft:overworld", null, null,
            java.util.stream.IntStream.range(0, 6).mapToObj(index ->
                new net.methanium.veiled.map.model.position.PlayerSlot(new PositionRegion(index, 0, 0, 0, 0, 1),
                    new PositionRegion(index, 0, 0, 0, 0, 1))).toList(),
            List.of(new PositionRegion(0, 0, 0, 0, 0, 1)), net.methanium.veiled.config.model.GameConfigs.standard(), 1);
        var roster = new RoleRoster(assignments, selected, counts);
        GameSession session = new GameSession(MatchId.create(), new FakeMatchHost(), config, configuration, map.matchMap(), players,
            roster, 0L, new HandStateService(), new InMemoryMatchAuditStore(), ContentCatalog.fromRegistries());

        session.start();

        GamePlayer drunk = session.players().stream().filter(player -> player.role().definition().id().equals("drunk"))
            .findFirst().orElseThrow();
        assertTrue(Set.of("monk", "empath", "soldier", "slayer").contains(drunk.role().apparentDefinition().id()));
        assertFalse(session.roster().containsRole(drunk.role().apparentDefinition().id()));
        GamePlayer imp = session.players().stream().filter(player -> player.role().definition().id().equals("imp"))
            .findFirst().orElseThrow();
        var instigatorClaims = imp.knowledge().entries().stream()
            .filter(entry -> entry.source().equals("instigator_safe_claims")).findFirst().orElseThrow().value().roleIds();
        assertEquals(2, Set.copyOf(instigatorClaims).size());
        assertFalse(instigatorClaims.contains(drunk.role().apparentDefinition().id()));
        GamePlayer poisoner = session.players().stream().filter(player -> player.role().definition().id().equals("poisoner"))
            .findFirst().orElseThrow();
        var snitchClaims = poisoner.knowledge().entries().stream()
            .filter(entry -> entry.source().equals("snitch_safe_claims")).findFirst().orElseThrow().value().roleIds();
        assertEquals(3, Set.copyOf(snitchClaims).size());
        assertFalse(snitchClaims.contains(drunk.role().apparentDefinition().id()));
    }

    private static GameSession sessionWithPool(Set<String> pool) {
        return sessionWithPool(pool, List.of());
    }

    private static GameSession sessionWithPool(Set<String> pool, List<String> selectedIds) {
        var counts = new RosterCounts(3, 1, 0, 1);
        var configuration = new net.methanium.veiled.game.content.role.roster.model.RosterConfiguration(counts, pool);
        var config = TestSessionFactory.fastConfig().build();
        List<UUID> ids = java.util.stream.IntStream.range(0, 5).mapToObj(ignored -> UUID.randomUUID()).toList();
        Map<UUID, GamePlayer> players = new LinkedHashMap<>();
        ids.forEach(id -> players.put(id, new GamePlayer(id, 1)));
        var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "integration", "Integration", "minecraft:overworld",
            null, null, List.of(), List.of(new PositionRegion(0, 0, 0, 0, 0, 1)),
            net.methanium.veiled.config.model.GameConfigs.standard(), 1);
        var selected = selectedIds.stream().map(RoleRegistry::get).toList();
        Map<UUID, net.methanium.veiled.game.content.role.definition.RoleDefinition> assignments = new LinkedHashMap<>();
        for (int index = 0; index < selected.size(); index++) assignments.put(ids.get(index), selected.get(index));
        return new GameSession(MatchId.create(), new FakeMatchHost(), config, configuration, map.matchMap(), players,
            new RoleRoster(assignments, selected, counts), 0L, new HandStateService(),
            new InMemoryMatchAuditStore(), ContentCatalog.fromRegistries());
    }
}
