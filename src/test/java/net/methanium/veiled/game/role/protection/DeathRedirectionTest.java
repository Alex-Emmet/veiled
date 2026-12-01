package net.methanium.veiled.game.role.protection;

import net.methanium.veiled.game.participant.player.PlayerTestAccess;
import net.methanium.veiled.game.mechanics.death.model.*;
import net.methanium.veiled.game.mechanics.death.rules.*;

import net.methanium.veiled.game.content.*;
import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.content.ContentCatalog;
import net.methanium.veiled.game.mechanics.death.model.DeathCause;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchId;
import net.methanium.veiled.game.fixtures.FakeMatchHost;
import net.methanium.veiled.game.fixtures.TestSessionFactory;

import net.methanium.veiled.server.match.*;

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

import net.methanium.veiled.debug.InMemoryMatchAuditStore;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityRegistry;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.action.resolution.AbilityResolution;
import net.methanium.veiled.game.mechanics.action.resolution.EffectResolver;
import net.methanium.veiled.game.mechanics.action.effect.life.LethalAttempt;
import net.methanium.veiled.game.mechanics.action.effect.life.LethalPolicy;
import net.methanium.veiled.game.mechanics.action.effect.life.ProtectionEffect;
import net.methanium.veiled.game.mechanics.action.resolution.ResolutionAccumulator;
import net.methanium.veiled.game.mechanics.death.model.AttackKind;
import net.methanium.veiled.game.mechanics.death.rules.DeathInterceptor;
import net.methanium.veiled.game.mechanics.death.rules.DeathInterception;
import net.methanium.veiled.game.mechanics.death.model.DeathRequest;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.RoleDefinition;
import net.methanium.veiled.game.content.role.definition.RoleInstance;
import net.methanium.veiled.game.content.role.definition.RoleModifierBinding;
import net.methanium.veiled.game.content.role.definition.RoleRegistry;
import net.methanium.veiled.game.content.role.roster.model.RoleRoster;
import net.methanium.veiled.game.content.role.roster.model.RosterCounts;
import net.methanium.veiled.game.content.role.roster.model.RosterModifiers;
import net.methanium.veiled.game.content.role.definition.RoleScores;
import net.methanium.veiled.game.content.role.setup.RoleSetupHooks;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.position.PlayerSlot;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.game.mechanics.meeting.HandStateService;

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
                net.methanium.veiled.game.mechanics.death.rules.LethalAttackScope.ANY)));

        assertTrue(fixture.a.alive());
        assertTrue(fixture.b.alive());
    }

    @Test
    void redirectedVictimCanBeProtected() {
        Fixture fixture = new Fixture("redirect-b", "ordinary");
        fixture.resolveProtectedRedirect();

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
        fixture.resolveProtectedRedirect();

        assertTrue(fixture.a.alive());
        assertTrue(fixture.b.alive());
        assertTrue(fixture.c.alive());
    }

    @Test
    void protectionAtEndOfRedirectChainPreventsFinalDeath() {
        Fixture fixture = new Fixture("redirect-b", "ordinary");
        fixture.resolve(fixture.a, AttackKind.ABILITY_KILL, List.of(
            new ProtectionEffect(fixture.protector.id(), fixture.c.id(), "test",
                net.methanium.veiled.game.mechanics.death.rules.LethalAttackScope.ANY)));

        assertTrue(fixture.a.alive());
        assertTrue(fixture.b.alive());
        assertTrue(fixture.c.alive());
    }

    @Test
    void protectionFiltersIndividualAttackKinds() {
        Fixture fixture = new Fixture("ordinary", "ordinary");
        ResolutionAccumulator effects = new ResolutionAccumulator();
        effects.protect(new ProtectionEffect(fixture.protector.id(), fixture.a.id(), "test",
            net.methanium.veiled.game.mechanics.death.rules.LethalAttackScope.INSTIGATOR_NIGHT_KILL));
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
        PlayerTestAccess.setRole(fixture.a, new RoleInstance(RoleRegistry.get("washerwoman")));
        ResolutionAccumulator effects = new ResolutionAccumulator();
        effects.redirectLethal(new net.methanium.veiled.game.mechanics.action.effect.life.LethalRedirectEffect(
            fixture.protector.id(), fixture.a.id(), fixture.protector.id(), "bodyguard_guard",
            net.methanium.veiled.game.mechanics.death.rules.LethalAttackScope.INSTIGATOR_NIGHT_KILL));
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

    @Test
    void bodyguardRedirectChecksGuardedAndGuardDefensesFirst() {
        for (boolean guardProtected : List.of(false, true)) {
            Fixture fixture = new Fixture("ordinary", "ordinary");
            var effects = new ResolutionAccumulator();
            effects.redirectLethal(new net.methanium.veiled.game.mechanics.action.effect.life.LethalRedirectEffect(
                fixture.protector.id(), fixture.a.id(), fixture.protector.id(), "bodyguard_guard",
                net.methanium.veiled.game.mechanics.death.rules.LethalAttackScope.INSTIGATOR_NIGHT_KILL));
            effects.protect(new ProtectionEffect(fixture.source.id(), guardProtected ? fixture.protector.id() : fixture.a.id(),
                "test", net.methanium.veiled.game.mechanics.death.rules.LethalAttackScope.ANY));
            effects.lethal(new LethalAttempt(fixture.source.id(), fixture.a.id(), "imp_kill", AttackKind.DEMON_NIGHT_KILL, LethalPolicy.NORMAL));
            fixture.apply(effects);
            assertTrue(fixture.a.alive());
            assertTrue(fixture.protector.alive());
            var receptions = receptions(fixture);
            assertEquals(List.of(guardProtected ? fixture.protector.id() : fixture.a.id()), receptions);
        }
    }

    @Test
    void bodyguardDoesNotRedirectAnImmuneTarget() {
        Fixture fixture = new Fixture("ordinary", "ordinary");
        PlayerTestAccess.setRole(fixture.a, new RoleInstance(RoleRegistry.get("soldier")));
        fixture.resolveBodyguardAttack();
        assertTrue(fixture.a.alive());
        assertTrue(fixture.protector.alive());
        assertEquals(List.of(fixture.a.id()), receptions(fixture));
    }

    @Test
    void deadBodyguardAbsorbsRedirectWithoutReception() {
        Fixture fixture = new Fixture("ordinary", "ordinary");
        fixture.protector.markDead();
        fixture.resolveBodyguardAttack();
        assertTrue(fixture.a.alive());
        assertTrue(receptions(fixture).isEmpty());
    }

    @Test
    void identicalContributionsRetainReceptionThroughPartialInterception() {
        for (boolean defer : List.of(false, true)) {
            Fixture fixture = new Fixture("ordinary", "ordinary");
            var first = new DeathInterceptor() {
                @Override public int order() { return 0; }
                @Override public DeathInterception intercept(net.methanium.veiled.game.mechanics.death.rules.DeathInterceptionContext context,
                        DeathRequest request) {
                    if (!request.victim().equals(fixture.a.id())) return new DeathInterception.Unchanged(request);
                    return defer ? new DeathInterception.Deferred(context.session().schedule().postpone(request.onlyFirstAttempt()), request.remainingAttempts())
                        : new DeathInterception.PreventedFirst(request.remainingAttempts());
                }
            };
            var redirect = new DeathInterceptor() {
                @Override public int order() { return 1; }
                @Override public DeathInterception intercept(net.methanium.veiled.game.mechanics.death.rules.DeathInterceptionContext context,
                        DeathRequest request) {
                    return request.victim().equals(fixture.a.id())
                        ? new DeathInterception.Redirected(request.retarget(fixture.b.id(), null))
                        : new DeathInterception.Unchanged(request);
                }
            };
            var original = RoleRegistry.get("washerwoman");
            PlayerTestAccess.setRole(fixture.a, new RoleInstance(new RoleDefinition("trace_test", original.text(), Team.GOOD, RoleArchetype.VILLAGER,
                List.of(), RosterModifiers.NONE, List.of(), List.of(),
                List.of(RoleModifierBinding.aliveOnly("partial", first), RoleModifierBinding.aliveOnly("redirect", redirect)),
                List.of(), List.of(), RoleScores.UNSCORED, RoleSetupHooks.NONE, List.of(), List.of())));
            var effects = new ResolutionAccumulator();
            var attack = new LethalAttempt(fixture.source.id(), fixture.a.id(), "imp_kill", AttackKind.DEMON_NIGHT_KILL, LethalPolicy.NORMAL);
            effects.lethal(attack);
            effects.lethal(attack);
            fixture.apply(effects);
            assertTrue(fixture.a.alive());
            assertFalse(fixture.b.alive());
            assertEquals(List.of(fixture.a.id(), fixture.b.id()), receptions(fixture));
        }
    }

    private static List<UUID> receptions(Fixture fixture) {
        return fixture.session.ledger().timeline().stream().map(fact -> fact.value())
            .filter(net.methanium.veiled.game.history.life.AttackReception.class::isInstance)
            .map(net.methanium.veiled.game.history.life.AttackReception.class::cast)
            .map(net.methanium.veiled.game.history.life.AttackReception::recipient).toList();
    }

    private static RoleDefinition redirectRole(String id, UUID replacement) {
        DeathInterceptor interceptor = (context, request) -> new DeathInterception.Redirected(
            request.retarget(replacement, null));
        return new RoleDefinition(id, "role.test." + id + ".name", "role.test." + id + ".description",
            Team.GOOD, RoleArchetype.VILLAGER, List.of(), RosterModifiers.NONE, List.of(), List.of(),
            List.of(RoleModifierBinding.aliveOnly(id + "_redirect", interceptor)), List.of(), List.of(), RoleScores.UNSCORED,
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
            var configuration = new net.methanium.veiled.game.content.role.roster.model.RosterConfiguration(
                counts, TestSessionFactory.allRoleIds());
            var config = TestSessionFactory.fastConfig().build();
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
                List.of(new PositionRegion(0, 0, 0, 0, 0, 1)), net.methanium.veiled.config.model.GameConfigs.standard(), 1);
            session = new GameSession(MatchId.create(), new FakeMatchHost(), config, configuration, map.matchMap(), players,
                new RoleRoster(Map.of(), List.of(), counts), 0L, new HandStateService(),
                new InMemoryMatchAuditStore(), ContentCatalog.fromRegistries());
            source = players.get(ids.get(0));
            protector = players.get(ids.get(1));
            a = players.get(ids.get(2));
            b = players.get(ids.get(3));
            c = players.get(ids.get(4));
            PlayerTestAccess.setRole(source, new RoleInstance(RoleRegistry.get("imp")));
            PlayerTestAccess.setRole(protector, new RoleInstance(RoleRegistry.get("washerwoman")));
            PlayerTestAccess.setRole(a, new RoleInstance(redirectRole("redirect-a", b.id())));
            PlayerTestAccess.setRole(b, new RoleInstance(switch (bRole) {
                case "redirect-b" -> redirectRole("redirect-b", c.id());
                default -> RoleRegistry.get("washerwoman");
            }));
            PlayerTestAccess.setRole(c, new RoleInstance("redirect-c".equals(cRole)
                ? redirectRole("redirect-c", a.id()) : RoleRegistry.get("washerwoman")));
        }

        private void resolve(GamePlayer target, AttackKind kind, List<ProtectionEffect> protections) {
            ResolutionAccumulator effects = new ResolutionAccumulator();
            protections.forEach(effects::protect);
            effects.lethal(new LethalAttempt(source.id(), target.id(), "test_attack", kind, LethalPolicy.NORMAL));
            apply(effects);
        }

        private void resolveProtectedRedirect() {
            resolve(a, AttackKind.ABILITY_KILL, List.of(new ProtectionEffect(protector.id(), b.id(), "test",
                net.methanium.veiled.game.mechanics.death.rules.LethalAttackScope.ANY)));
        }

        private void resolveBodyguardAttack() {
            var effects = new ResolutionAccumulator();
            effects.redirectLethal(new net.methanium.veiled.game.mechanics.action.effect.life.LethalRedirectEffect(
                protector.id(), a.id(), protector.id(), "bodyguard_guard",
                net.methanium.veiled.game.mechanics.death.rules.LethalAttackScope.INSTIGATOR_NIGHT_KILL));
            effects.lethal(new LethalAttempt(source.id(), a.id(), "imp_kill", AttackKind.DEMON_NIGHT_KILL, LethalPolicy.NORMAL));
            apply(effects);
        }

        private void apply(ResolutionAccumulator effects) {
            var ability = new AbilityInstance(session.content().ability("imp_kill"));
            var intent = new AbilityIntent(source.id(), ability.instanceId(), new AbilityTarget.NoTarget());
            new EffectResolver(session).apply(List.of(new AbilityResolution(ability, intent, effects, true)),
                net.methanium.veiled.game.mechanics.death.model.DeathCause.NIGHT_KILL);
        }
    }
}
