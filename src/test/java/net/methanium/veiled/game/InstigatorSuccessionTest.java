package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.ability.AbilityInstance;
import net.methanium.veiled.game.ability.AbilityRegistry;
import net.methanium.veiled.game.action.ResolutionAccumulator;
import net.methanium.veiled.game.action.ResolutionContext;
import net.methanium.veiled.game.ability.AbilityIntent;
import net.methanium.veiled.game.death.DeathRecord;
import net.methanium.veiled.game.death.DeathRequest;
import net.methanium.veiled.game.death.DeathSource;
import net.methanium.veiled.game.death.AttackKind;
import net.methanium.veiled.game.event.GameEvent;
import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.role.RoleInstance;
import net.methanium.veiled.game.role.RoleRegistry;
import net.methanium.veiled.game.role.Team;

class InstigatorSuccessionTest {
    @BeforeEach
    void setup() {
        AbilityRegistry.initialize();
        RoleRegistry.initialize();
    }

    @Test
    void impSuccessionTransformsLivingAccomplice() {
        GameSession session = TestSessionFactory.create(3);
        var imp = session.players().getFirst();
        var accomplice = session.players().get(1);
        imp.setRole(new RoleInstance(RoleRegistry.get("imp")));
        accomplice.setRole(new RoleInstance(RoleRegistry.get("poisoner")));
        imp.markDead();
        var ability = new AbilityInstance(AbilityRegistry.get("imp_succession"));
        imp.abilities().add(ability);

        var effects = new ResolutionAccumulator();
        var effect = ability.definition().effect().resolve(
            new ResolutionContext(session, ability, new GameEvent.PlayerDied(
                new DeathRecord(imp.id(), DeathCause.NIGHT_KILL, 1, MatchPhase.NIGHT_RESOLUTION, List.of()))),
            new AbilityIntent(imp.id(), ability.instanceId(), new net.methanium.veiled.game.ability.AbilityTarget.NoTarget()),
            effects
        );

        assertEquals(true, effect);
        assertEquals(1, effects.transformations().size());
        assertEquals(accomplice.id(), effects.transformations().getFirst().target());
        assertEquals("imp", effects.transformations().getFirst().newRoleId());
    }

    @Test
    void scarletWomanTakesNormallyDyingShabaloth() {
        GameSession session = TestSessionFactory.create(6);
        assignDefaults(session);
        var shabaloth = session.players().get(0);
        var scarlet = session.players().get(1);
        assign(session, shabaloth, "shabaloth");
        assign(session, scarlet, "scarlet_woman", "scarlet_woman_change");

        DeathRecord death = kill(session, shabaloth, List.of());
        session.resolveEvent(new GameEvent.PlayerDied(death));

        assertEquals("shabaloth", scarlet.role().definition().id());
    }

    @Test
    void scarletWomanTakesNormallyDyingImp() {
        assertScarletTakesNormallyDyingRole("imp");
    }

    @Test
    void scarletWomanTakesNormallyDyingGreaterImp() {
        assertScarletTakesNormallyDyingRole("greater_imp");
    }

    @Test
    void scarletWomanTakesNormallyDyingPo() {
        assertScarletTakesNormallyDyingRole("po");
    }

    @Test void scarletWomanTakesNormallyDyingHitman() { assertScarletTakesNormallyDyingRole("hitman"); }
    @Test void scarletWomanTakesNormallyDyingHunter() { assertScarletTakesNormallyDyingRole("hunter"); }
    @Test void scarletWomanTakesNormallyDyingScythe() { assertScarletTakesNormallyDyingRole("scythe"); }
    @Test void scarletWomanTakesNormallyDyingPlaguebearer() { assertScarletTakesNormallyDyingRole("plaguebearer"); }
    @Test void scarletWomanTakesNormallyDyingDevourer() { assertScarletTakesNormallyDyingRole("devourer"); }

    @Test
    void scarletWomanDoesNotClaimBelowFiveLivingPlayers() {
        GameSession session = TestSessionFactory.create(6);
        assignDefaults(session);
        var shabaloth = session.players().get(0);
        var scarlet = session.players().get(1);
        assign(session, shabaloth, "shabaloth");
        assign(session, scarlet, "scarlet_woman", "scarlet_woman_change");
        session.players().get(2).markDead();
        session.players().get(3).markDead();

        session.resolveEvent(new GameEvent.PlayerDied(kill(session, shabaloth, List.of())));

        assertEquals("scarlet_woman", scarlet.role().definition().id());
    }

    @Test
    void deadScarletWomanDoesNotClaimInstigator() {
        GameSession session = TestSessionFactory.create(6);
        assignDefaults(session);
        var shabaloth = session.players().get(0);
        var scarlet = session.players().get(1);
        assign(session, shabaloth, "shabaloth");
        assign(session, scarlet, "scarlet_woman", "scarlet_woman_change");
        scarlet.markDead();

        session.resolveEvent(new GameEvent.PlayerDied(kill(session, shabaloth, List.of())));

        assertEquals("scarlet_woman", scarlet.role().definition().id());
    }

    @Test
    void impSelfKillDoesNotCreateScarletClaim() {
        GameSession session = TestSessionFactory.create(6);
        assignDefaults(session);
        var imp = session.players().get(0);
        var scarlet = session.players().get(1);
        assign(session, imp, "imp", "imp_succession");
        assign(session, scarlet, "scarlet_woman", "scarlet_woman_change");
        assign(session, session.players().get(2), "poisoner");

        DeathRecord death = selfKill(session, imp, "imp_kill");
        session.resolveEvent(new GameEvent.PlayerDied(death));

        long livingImps = session.players().stream().filter(net.methanium.veiled.game.player.GamePlayer::alive)
            .filter(player -> player.role().definition().id().equals("imp")).count();
        assertEquals(1, livingImps);
    }

    @Test
    void greaterImpSelfKillDoesNotCreateScarletClaim() {
        GameSession session = TestSessionFactory.create(6);
        assignDefaults(session);
        var greaterImp = session.players().get(0);
        var scarlet = session.players().get(1);
        assign(session, greaterImp, "greater_imp", "greater_imp_succession");
        assign(session, scarlet, "scarlet_woman", "scarlet_woman_change");
        assign(session, session.players().get(2), "poisoner");

        session.resolveEvent(new GameEvent.PlayerDied(selfKill(session, greaterImp, "greater_imp_kill")));

        long successors = session.players().stream().filter(net.methanium.veiled.game.player.GamePlayer::alive)
            .filter(player -> player.role().definition().id().equals("greater_imp")).count();
        assertEquals(1, successors);
    }

    @Test
    void impSuccessionCanChooseScarletWomanAsOnlyAccomplice() {
        GameSession session = TestSessionFactory.create(6);
        assignDefaults(session);
        var imp = session.players().get(0);
        var scarlet = session.players().get(1);
        assign(session, imp, "imp", "imp_succession");
        assign(session, scarlet, "scarlet_woman", "scarlet_woman_change");

        session.resolveEvent(new GameEvent.PlayerDied(selfKill(session, imp, "imp_kill")));

        assertEquals("imp", scarlet.role().definition().id());
    }

    @Test
    void impSelfKillDoesNotConsumeFirstClaimableDeathInBatch() {
        GameSession session = TestSessionFactory.create(6);
        assignDefaults(session);
        var imp = session.players().get(0);
        var shabaloth = session.players().get(1);
        var scarlet = session.players().get(2);
        var poisoner = session.players().get(3);
        assign(session, imp, "imp", "imp_succession");
        assign(session, shabaloth, "shabaloth");
        assign(session, scarlet, "scarlet_woman", "scarlet_woman_change");
        assign(session, poisoner, "poisoner");

        List<DeathRecord> deaths = session.deaths().resolve(List.of(
            selfKillRequest(imp, "imp_kill"),
            normalDeathRequest(shabaloth)));
        session.resolveEvents(deaths.stream().map(GameEvent.PlayerDied::new)
            .map(event -> (GameEvent) event).toList());

        assertEquals("shabaloth", scarlet.role().definition().id());
        assertEquals("imp", poisoner.role().definition().id());
    }

    @Test
    void greaterImpSelfKillDoesNotConsumeFirstClaimableDeathInBatch() {
        GameSession session = TestSessionFactory.create(6);
        assignDefaults(session);
        var greaterImp = session.players().get(0);
        var shabaloth = session.players().get(1);
        var scarlet = session.players().get(2);
        var poisoner = session.players().get(3);
        assign(session, greaterImp, "greater_imp", "greater_imp_succession");
        assign(session, shabaloth, "shabaloth");
        assign(session, scarlet, "scarlet_woman", "scarlet_woman_change");
        assign(session, poisoner, "poisoner");

        List<DeathRecord> deaths = session.deaths().resolve(List.of(
            selfKillRequest(greaterImp, "greater_imp_kill"), normalDeathRequest(shabaloth)));
        session.resolveEvents(deaths.stream().map(GameEvent.PlayerDied::new)
            .map(event -> (GameEvent) event).toList());

        assertEquals("shabaloth", scarlet.role().definition().id());
        assertEquals("greater_imp", poisoner.role().definition().id());
    }

    @Test
    void firstOfTwoOrdinaryInstigatorDeathsDeterminesScarletClaim() {
        GameSession session = TestSessionFactory.create(6);
        assignDefaults(session);
        var shabaloth = session.players().get(0);
        var po = session.players().get(1);
        var scarlet = session.players().get(2);
        assign(session, shabaloth, "shabaloth");
        assign(session, po, "po");
        assign(session, scarlet, "scarlet_woman", "scarlet_woman_change");

        List<DeathRecord> deaths = session.deaths().resolve(List.of(
            normalDeathRequest(shabaloth), normalDeathRequest(po)));
        session.resolveEvents(deaths.stream().map(GameEvent.PlayerDied::new)
            .map(event -> (GameEvent) event).toList());

        assertEquals("shabaloth", scarlet.role().definition().id());
    }

    @Test
    void ordinaryInstigatorDeathDoesNotTransformScarletWhileAnotherInstigatorLives() {
        GameSession session = TestSessionFactory.create(6);
        assignDefaults(session);
        var deadInstigator = session.players().get(0);
        var survivingInstigator = session.players().get(1);
        var scarlet = session.players().get(2);
        assign(session, deadInstigator, "shabaloth");
        assign(session, survivingInstigator, "po");
        assign(session, scarlet, "scarlet_woman", "scarlet_woman_change");

        session.resolveEvent(new GameEvent.PlayerDied(kill(session, deadInstigator, List.of())));

        assertEquals("scarlet_woman", scarlet.role().definition().id());
    }

    private static void assign(GameSession session, net.methanium.veiled.game.player.GamePlayer player,
            String roleId, String... abilityIds) {
        player.setRole(new RoleInstance(RoleRegistry.get(roleId)));
        for (String abilityId : abilityIds) player.abilities().add(new AbilityInstance(AbilityRegistry.get(abilityId)));
    }

    private static void assignDefaults(GameSession session) {
        session.players().forEach(player -> assign(session, player, "washerwoman"));
    }

    private static void assertScarletTakesNormallyDyingRole(String roleId) {
        GameSession session = TestSessionFactory.create(6);
        assignDefaults(session);
        var instigator = session.players().get(0);
        var scarlet = session.players().get(1);
        assign(session, instigator, roleId);
        assign(session, scarlet, "scarlet_woman", "scarlet_woman_change");

        session.resolveEvent(new GameEvent.PlayerDied(kill(session, instigator, List.of())));

        assertEquals(roleId, scarlet.role().definition().id());
    }

    private static DeathRecord kill(GameSession session, net.methanium.veiled.game.player.GamePlayer player,
            List<DeathSource> sources) {
        return session.deaths().resolve(List.of(new DeathRequest(player.id(), DeathCause.ABILITY, sources, false))).stream()
            .findFirst().orElseThrow();
    }

    private static DeathRecord selfKill(GameSession session, net.methanium.veiled.game.player.GamePlayer imp,
            String abilityId) {
        return session.deaths().resolve(List.of(selfKillRequest(imp, abilityId))).stream().findFirst().orElseThrow();
    }

    private static DeathRequest selfKillRequest(net.methanium.veiled.game.player.GamePlayer imp, String abilityId) {
        return new DeathRequest(imp.id(), DeathCause.NIGHT_KILL, List.of(new DeathSource(imp.id(), abilityId,
            AttackKind.DEMON_NIGHT_KILL, Team.BAD, RoleArchetype.INSTIGATOR)), false);
    }

    private static DeathRequest normalDeathRequest(net.methanium.veiled.game.player.GamePlayer player) {
        return new DeathRequest(player.id(), DeathCause.ABILITY, List.of(new DeathSource(UUID.randomUUID(),
            "ordinary_death", AttackKind.ABILITY_KILL, Team.GOOD, RoleArchetype.VILLAGER)), false);
    }
}
