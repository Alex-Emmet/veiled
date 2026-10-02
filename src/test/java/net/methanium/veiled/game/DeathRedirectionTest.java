package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import net.methanium.veiled.config.GameConfig;
import net.methanium.veiled.debug.InMemoryMatchAuditStore;
import net.methanium.veiled.game.ability.AbilityInstance;
import net.methanium.veiled.game.ability.AbilityIntent;
import net.methanium.veiled.game.ability.AbilityRegistry;
import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.game.action.AbilityResolution;
import net.methanium.veiled.game.action.EffectResolver;
import net.methanium.veiled.game.action.LethalAttempt;
import net.methanium.veiled.game.action.LethalPolicy;
import net.methanium.veiled.game.action.ProtectionEffect;
import net.methanium.veiled.game.action.ResolutionAccumulator;
import net.methanium.veiled.game.death.AttackKind;
import net.methanium.veiled.game.death.DeathInterceptor;
import net.methanium.veiled.game.death.DeathInterception;
import net.methanium.veiled.game.death.DeathRequest;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.role.RoleDefinition;
import net.methanium.veiled.game.role.RoleInstance;
import net.methanium.veiled.game.role.RoleModifierBinding;
import net.methanium.veiled.game.role.RoleRegistry;
import net.methanium.veiled.game.role.RoleRoster;
import net.methanium.veiled.game.role.RosterCounts;
import net.methanium.veiled.game.role.RosterModifiers;
import net.methanium.veiled.game.role.RoleScores;
import net.methanium.veiled.game.role.RoleSetupHooks;
import net.methanium.veiled.game.role.Team;
import net.methanium.veiled.map.MapDefinition;
import net.methanium.veiled.map.PlayerSlot;
import net.methanium.veiled.map.PositionRegion;
import net.methanium.veiled.server.HandStateService;

class DeathRedirectionTest {
    private static final Set<String> POOL = Set.of("washerwoman", "librarian", "chef", "monk", "butler",
        "drunk", "poisoner", "spy", "imp");

    @BeforeAll
    static void initializeContent() {
        AbilityRegistry.initialize();
        RoleRegistry.initialize();
    }

    @Test
    void protectionStopsDeathBeforeRedirect() {
        Fixture fixture = new Fixture("redirect-a", "ordinary");
        fixture.resolve(fixture.a, AttackKind.ABILITY_KILL, List.of(
            new ProtectionEffect(fixture.protector.id(), fixture.a.id(), "test",
                net.methanium.veiled.game.death.LethalAttackScope.ANY)));

        assertTrue(fixture.a.alive());
        assertTrue(fixture.b.alive());
    }

    @Test
    void redirectedVictimCanBeProtected() {
        Fixture fixture = new Fixture("redirect-b", "ordinary");
        fixture.resolve(fixture.a, AttackKind.ABILITY_KILL, List.of(
            new ProtectionEffect(fixture.protector.id(), fixture.b.id(), "test",
                net.methanium.veiled.game.death.LethalAttackScope.ANY)));

        assertTrue(fixture.a.alive());
        assertTrue(fixture.b.alive());
    }

    @Test
    void redirectedVictimCanRedirectAgain() {
        Fixture fixture = new Fixture("redirect-b", "ordinary");
        fixture.resolve(fixture.a, AttackKind.ABILITY_KILL, List.of());

        assertTrue(fixture.a.alive());
        assertTrue(fixture.b.alive());
        assertFalse(fixture.c.alive());
    }

    @Test
    void protectionStopsRedirectedVictimFromRedirectingAgain() {
        Fixture fixture = new Fixture("redirect-b", "ordinary");
        fixture.resolve(fixture.a, AttackKind.ABILITY_KILL, List.of(
            new ProtectionEffect(fixture.protector.id(), fixture.b.id(), "test",
                net.methanium.veiled.game.death.LethalAttackScope.ANY)));

        assertTrue(fixture.a.alive());
        assertTrue(fixture.b.alive());
        assertTrue(fixture.c.alive());
    }

    @Test
    void protectionAtEndOfRedirectChainPreventsFinalDeath() {
        Fixture fixture = new Fixture("redirect-b", "ordinary");
        fixture.resolve(fixture.a, AttackKind.ABILITY_KILL, List.of(
            new ProtectionEffect(fixture.protector.id(), fixture.c.id(), "test",
                net.methanium.veiled.game.death.LethalAttackScope.ANY)));

        assertTrue(fixture.a.alive());
        assertTrue(fixture.b.alive());
        assertTrue(fixture.c.alive());
    }

    @Test
    void protectionFiltersIndividualAttackKinds() {
        Fixture fixture = new Fixture("ordinary", "ordinary");
        ResolutionAccumulator effects = new ResolutionAccumulator();
        effects.protect(new ProtectionEffect(fixture.protector.id(), fixture.a.id(), "test",
            net.methanium.veiled.game.death.LethalAttackScope.INSTIGATOR_NIGHT_KILL));
        effects.lethal(new LethalAttempt(fixture.source.id(), fixture.a.id(), "demon",
            AttackKind.DEMON_NIGHT_KILL, LethalPolicy.NORMAL));
        effects.lethal(new LethalAttempt(fixture.source.id(), fixture.a.id(), "ability",
            AttackKind.ABILITY_KILL, LethalPolicy.NORMAL));
        fixture.apply(effects);

        assertTrue(fixture.a.alive());
        assertFalse(fixture.b.alive());
    }

    @Test
    void redirectCycleTerminatesWithOneFinalDeath() {
        Fixture fixture = new Fixture("redirect-b", "redirect-c");
        fixture.resolve(fixture.a, AttackKind.ABILITY_KILL, List.of());

        assertTrue(fixture.a.alive());
        assertTrue(fixture.b.alive());
        assertFalse(fixture.c.alive());
        assertEquals(1, fixture.session.ledger().deaths().size());
    }

    @Test
    void transientGuardRedirectsOnlyMatchingLethalContribution() {
        Fixture fixture = new Fixture("ordinary", "ordinary");
        fixture.a.setRole(new RoleInstance(RoleRegistry.get("washerwoman")));
        ResolutionAccumulator effects = new ResolutionAccumulator();
        effects.redirectLethal(new net.methanium.veiled.game.action.LethalRedirectEffect(
            fixture.protector.id(), fixture.a.id(), fixture.protector.id(), "bodyguard_guard",
            net.methanium.veiled.game.death.LethalAttackScope.INSTIGATOR_NIGHT_KILL));
        effects.lethal(new LethalAttempt(fixture.source.id(), fixture.a.id(), "imp_kill",
            AttackKind.DEMON_NIGHT_KILL, LethalPolicy.NORMAL));
        effects.lethal(new LethalAttempt(fixture.source.id(), fixture.a.id(), "special_kill",
            AttackKind.SPECIAL, LethalPolicy.NORMAL));

        fixture.apply(effects);

        assertFalse(fixture.a.alive());
        assertFalse(fixture.protector.alive());
        var redirectedDeath = fixture.session.ledger().latestDeath(fixture.protector.id()).orElseThrow();
        assertEquals(fixture.source.id(), redirectedDeath.sources().getFirst().actor());
        assertEquals("special_kill", fixture.session.ledger().latestDeath(fixture.a.id()).orElseThrow()
            .sources().getFirst().abilityId());
    }

    private static RoleDefinition redirectRole(String id, UUID replacement) {
        DeathInterceptor interceptor = (context, request) -> new DeathInterception.Redirected(
            new DeathRequest(replacement, request.cause(), request.sources(), request.replaceable(), request.attempts()));
        return new RoleDefinition(id, "role.test." + id + ".name", "role.test." + id + ".description",
            Team.GOOD, RoleArchetype.VILLAGER, List.of(), RosterModifiers.NONE, List.of(), List.of(),
            List.of(RoleModifierBinding.aliveOnly(interceptor)), List.of(), List.of(), RoleScores.UNSCORED,
            RoleSetupHooks.NONE, List.of(), List.of());
    }

    private static final class Fixture {
        private final GameSession session;
        private final GamePlayer source;
        private final GamePlayer protector;
        private final GamePlayer a;
        private final GamePlayer b;
        private final GamePlayer c;

        private Fixture(String bRole, String cRole) {
            List<UUID> ids = java.util.stream.IntStream.range(0, 5).mapToObj(ignored -> UUID.randomUUID()).toList();
            var counts = new RosterCounts(3, 1, 0, 1);
            var configuration = new net.methanium.veiled.game.role.RosterConfiguration(
                counts, TestSessionFactory.allRoleIds());
            var config = new GameConfig(1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1.0, 1, 1, 1, 1, 1, 1, 1, 1);
            Map<UUID, GamePlayer> players = new LinkedHashMap<>();
            for (UUID id : ids) {
                GamePlayer player = new GamePlayer(id, 1);
                player.setSeatIndex(players.size());
                players.put(id, player);
            }
            var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "death-redirection", "Death redirection",
                "minecraft:overworld", null, null,
                java.util.stream.IntStream.range(0, 5).mapToObj(index -> new PlayerSlot(
                    new PositionRegion(index, 0, 0, 0, 0, 1), new PositionRegion(index, 0, 0, 0, 0, 1))).toList(),
                List.of(new PositionRegion(0, 0, 0, 0, 0, 1)), net.methanium.veiled.config.GameConfigs.standard(), 1);
            session = new GameSession(MatchId.create(), new FakeMatchHost(), config, configuration, map, players,
                new RoleRoster(Map.of(), List.of(), counts), 0L, new HandStateService(),
                new InMemoryMatchAuditStore(), ContentCatalog.fromRegistries());
            source = players.get(ids.get(0));
            protector = players.get(ids.get(1));
            a = players.get(ids.get(2));
            b = players.get(ids.get(3));
            c = players.get(ids.get(4));
            source.setRole(new RoleInstance(RoleRegistry.get("imp")));
            protector.setRole(new RoleInstance(RoleRegistry.get("washerwoman")));
            a.setRole(new RoleInstance(redirectRole("redirect-a", b.id())));
            b.setRole(new RoleInstance(switch (bRole) {
                case "redirect-b" -> redirectRole("redirect-b", c.id());
                default -> RoleRegistry.get("washerwoman");
            }));
            c.setRole(new RoleInstance("redirect-c".equals(cRole)
                ? redirectRole("redirect-c", a.id()) : RoleRegistry.get("washerwoman")));
        }

        private void resolve(GamePlayer target, AttackKind kind, List<ProtectionEffect> protections) {
            ResolutionAccumulator effects = new ResolutionAccumulator();
            protections.forEach(effects::protect);
            effects.lethal(new LethalAttempt(source.id(), target.id(), "test_attack", kind, LethalPolicy.NORMAL));
            apply(effects);
        }

        private void apply(ResolutionAccumulator effects) {
            var ability = new AbilityInstance(session.content().ability("imp_kill"));
            var intent = new AbilityIntent(source.id(), ability.instanceId(), new AbilityTarget.NoTarget());
            new EffectResolver(session).apply(List.of(new AbilityResolution(ability, intent, effects, true)),
                net.methanium.veiled.game.DeathCause.NIGHT_KILL);
        }
    }
}
