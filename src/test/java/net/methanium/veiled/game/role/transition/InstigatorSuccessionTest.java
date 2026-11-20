package net.methanium.veiled.game.role.transition;

import net.methanium.veiled.game.mechanics.death.life.*;
import net.methanium.veiled.game.mechanics.death.model.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.mechanics.death.model.DeathCause;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.fixtures.TestSessionFactory;
import net.methanium.veiled.game.content.core.roles.policies.CorePotentialManRules;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityRegistry;
import net.methanium.veiled.game.mechanics.action.resolution.ResolutionAccumulator;
import net.methanium.veiled.game.mechanics.action.resolution.ResolutionContext;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent;
import net.methanium.veiled.game.mechanics.death.model.DeathRecord;
import net.methanium.veiled.game.mechanics.death.model.DeathRequest;
import net.methanium.veiled.game.mechanics.death.model.DeathSource;
import net.methanium.veiled.game.mechanics.death.model.AttackKind;
import net.methanium.veiled.game.mechanics.event.GameEvent;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.RoleInstance;
import net.methanium.veiled.game.content.role.definition.RoleRegistry;
import net.methanium.veiled.game.content.role.definition.Team;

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
                new DeathRecord(imp.id(), DeathCause.NIGHT_KILL, 1, MatchPhase.NIGHT_RESOLUTION, List.of())),
                net.methanium.veiled.game.mechanics.death.life.LifeBoundary.capture(imp)),
            new AbilityIntent(imp.id(), ability.instanceId(), new net.methanium.veiled.game.mechanics.ability.target.AbilityTarget.NoTarget()),
            effects
        );

        assertEquals(true, effect);
        assertEquals(1, effects.transformations().size());
        assertEquals(accomplice.id(), effects.transformations().getFirst().target());
        assertEquals("imp", effects.transformations().getFirst().newRoleId());
    }

    @Test
    void scarletWomanTakesNormallyDyingShabaloth() {
        GameSession session = shabalothAndScarlet(6);
        var shabaloth = session.players().get(0);
        var scarlet = session.players().get(1);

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
        GameSession session = shabalothAndScarlet(6);
        var shabaloth = session.players().get(0);
        var scarlet = session.players().get(1);
        var otherVictim = session.players().get(2);

        List<DeathRecord> deaths = session.deaths().resolve(List.of(
            normalDeathRequest(shabaloth), normalDeathRequest(otherVictim)));
        session.resolveEvents(deaths.stream().map(GameEvent.PlayerDied::new)
            .map(event -> (GameEvent) event).toList());

        assertEquals("scarlet_woman", scarlet.role().definition().id());
    }

    @Test
    void potentialManScarletEligibilityRequiresFiveSurvivorsOfTheRedirectedDeath() {
        GameSession session = shabalothAndScarlet(6);
        var shabaloth = session.players().getFirst();
        assertTrue(CorePotentialManRules.successionPossible(session, shabaloth.id()));

        session.players().getLast().markDead();
        assertFalse(CorePotentialManRules.successionPossible(session, shabaloth.id()));

        assign(session, shabaloth, "imp");
        assertTrue(CorePotentialManRules.successionPossible(session, shabaloth.id()));
    }

    @Test
    void potentialManImpFallbackUsesTheSimultaneousDeathCount() {
        GameSession session = shabalothAndScarlet(6);
        var imp = session.players().getFirst();
        var scarlet = session.players().get(1);
        assign(session, imp, "imp");
        var request = normalDeathRequest(imp).withSuccessionCause(SuccessionCause.POTENTIAL_MAN_REDIRECTION);

        session.deaths().resolve(List.of(request, normalDeathRequest(session.players().getLast())));

        assertEquals("imp", scarlet.role().definition().id());
    }

    @Test
    void deadScarletWomanDoesNotClaimInstigator() {
        GameSession session = shabalothAndScarlet(7);
        var shabaloth = session.players().get(0);
        var scarlet = session.players().get(1);
        scarlet.markDead();

        session.resolveEvent(new GameEvent.PlayerDied(kill(session, shabaloth, List.of())));

        assertEquals("scarlet_woman", scarlet.role().definition().id());
    }

    @Test
    void impSelfKillDoesNotCreateScarletClaim() {
        GameSession session = selfKillWithScarlet("imp", "imp_succession");
        var imp = session.players().get(0);
        var scarlet = session.players().get(1);

        DeathRecord death = selfKill(session, imp, "imp_kill");
        session.resolveEvent(new GameEvent.PlayerDied(death));

        long livingImps = session.players().stream().filter(net.methanium.veiled.game.participant.player.GamePlayer::alive)
            .filter(player -> player.role().definition().id().equals("imp")).count();
        assertEquals(1, livingImps);
    }

    @Test
    void greaterImpSelfKillDoesNotCreateScarletClaim() {
        GameSession session = selfKillWithScarlet("greater_imp", "greater_imp_succession");
        var greaterImp = session.players().get(0);
        var scarlet = session.players().get(1);

        session.resolveEvent(new GameEvent.PlayerDied(selfKill(session, greaterImp, "greater_imp_kill")));

        long successors = session.players().stream().filter(net.methanium.veiled.game.participant.player.GamePlayer::alive)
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
        var fixture = selfKillAndOrdinaryDeathBatch("imp", "imp_kill", "imp_succession");
        var scarlet = fixture.scarlet();
        var poisoner = fixture.poisoner();

        assertEquals("shabaloth", scarlet.role().definition().id());
        assertEquals("imp", poisoner.role().definition().id());
    }

    @Test
    void greaterImpSelfKillDoesNotConsumeFirstClaimableDeathInBatch() {
        var fixture = selfKillAndOrdinaryDeathBatch("greater_imp", "greater_imp_kill", "greater_imp_succession");
        var scarlet = fixture.scarlet();
        var poisoner = fixture.poisoner();

        assertEquals("shabaloth", scarlet.role().definition().id());
        assertEquals("greater_imp", poisoner.role().definition().id());
    }

    @Test
    void firstOfTwoOrdinaryInstigatorDeathsDeterminesScarletClaim() {
        GameSession session = twoInstigatorsAndScarlet();
        var shabaloth = session.players().get(0);
        var po = session.players().get(1);
        var scarlet = session.players().get(2);

        List<DeathRecord> deaths = session.deaths().resolve(List.of(
            normalDeathRequest(shabaloth), normalDeathRequest(po)));
        session.resolveEvents(deaths.stream().map(GameEvent.PlayerDied::new)
            .map(event -> (GameEvent) event).toList());

        assertEquals("shabaloth", scarlet.role().definition().id());
    }

    @Test
    void ordinaryInstigatorDeathDoesNotTransformScarletWhileAnotherInstigatorLives() {
        GameSession session = twoInstigatorsAndScarlet();
        var deadInstigator = session.players().get(0);
        var survivingInstigator = session.players().get(1);
        var scarlet = session.players().get(2);

        session.resolveEvent(new GameEvent.PlayerDied(kill(session, deadInstigator, List.of())));

        assertEquals("scarlet_woman", scarlet.role().definition().id());
    }

    private static void assign(GameSession session, net.methanium.veiled.game.participant.player.GamePlayer player,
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

    private static DeathRecord kill(GameSession session, net.methanium.veiled.game.participant.player.GamePlayer player,
            List<DeathSource> sources) {
        return session.deaths().resolve(List.of(new DeathRequest(player.id(), DeathCause.ABILITY, sources, false))).stream()
            .findFirst().orElseThrow();
    }

    private static DeathRecord selfKill(GameSession session, net.methanium.veiled.game.participant.player.GamePlayer imp,
            String abilityId) {
        return session.deaths().resolve(List.of(selfKillRequest(imp, abilityId))).stream().findFirst().orElseThrow();
    }

    private static DeathRequest selfKillRequest(net.methanium.veiled.game.participant.player.GamePlayer imp, String abilityId) {
        return new DeathRequest(imp.id(), DeathCause.NIGHT_KILL, List.of(new DeathSource(imp.id(), abilityId,
            AttackKind.DEMON_NIGHT_KILL, Team.BAD, RoleArchetype.INSTIGATOR)), false);
    }

    private static DeathRequest normalDeathRequest(net.methanium.veiled.game.participant.player.GamePlayer player) {
        return new DeathRequest(player.id(), DeathCause.ABILITY, List.of(new DeathSource(UUID.randomUUID(),
            "ordinary_death", AttackKind.ABILITY_KILL, Team.GOOD, RoleArchetype.VILLAGER)), false);
    }
    private static GameSession twoInstigatorsAndScarlet() {
        GameSession session = TestSessionFactory.create(7);
        assignDefaults(session);
        assign(session, session.players().get(0), "shabaloth");
        assign(session, session.players().get(1), "po");
        assign(session, session.players().get(2), "scarlet_woman", "scarlet_woman_change");
        return session;
    }

    private static GameSession selfKillWithScarlet(String role, String successionAbility) {
        GameSession session = TestSessionFactory.create(6);
        assignDefaults(session);
        assign(session, session.players().get(0), role, successionAbility);
        assign(session, session.players().get(1), "scarlet_woman", "scarlet_woman_change");
        assign(session, session.players().get(2), "poisoner");
        return session;
    }

    private static GameSession shabalothAndScarlet(int startingPlayers) {
        GameSession session = TestSessionFactory.create(startingPlayers);
        assignDefaults(session);
        assign(session, session.players().get(0), "shabaloth");
        assign(session, session.players().get(1), "scarlet_woman", "scarlet_woman_change");
        return session;
    }

    private record BatchFixture(net.methanium.veiled.game.participant.player.GamePlayer scarlet,
            net.methanium.veiled.game.participant.player.GamePlayer poisoner) {}

    private static BatchFixture selfKillAndOrdinaryDeathBatch(String role, String killAbility, String successionAbility) {
        GameSession session = TestSessionFactory.create(7);
        assignDefaults(session);
        var instigator = session.players().get(0);
        var shabaloth = session.players().get(1);
        var scarlet = session.players().get(2);
        var poisoner = session.players().get(3);
        assign(session, instigator, role, successionAbility);
        assign(session, shabaloth, "shabaloth");
        assign(session, scarlet, "scarlet_woman", "scarlet_woman_change");
        assign(session, poisoner, "poisoner");
        List<DeathRecord> deaths = session.deaths().resolve(List.of(
            selfKillRequest(instigator, killAbility), normalDeathRequest(shabaloth)));
        session.resolveEvents(deaths.stream().map(GameEvent.PlayerDied::new)
            .map(event -> (GameEvent) event).toList());
        return new BatchFixture(scarlet, poisoner);
    }


}
