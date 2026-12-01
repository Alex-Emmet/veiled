package net.methanium.veiled.game.role.transition;

import net.methanium.veiled.game.participant.player.PlayerTestAccess;
import net.methanium.veiled.game.mechanics.death.life.*;
import net.methanium.veiled.game.mechanics.death.model.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.mechanics.death.model.DeathCause;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.fixtures.TestSessionFactory;
import net.methanium.veiled.game.content.core.InstigatorSuccessionRules;
import net.methanium.veiled.game.history.role.RoleChangeRecord;
import net.methanium.veiled.game.history.role.SuccessionRecord;
import net.methanium.veiled.game.session.random.GameRandom;
import net.methanium.veiled.game.session.random.RandomDomain;
import net.methanium.veiled.game.session.state.SessionTestAccess;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.mechanics.ability.definition.AbilityDefinition;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.event.AbilityTrigger;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityRegistry;
import net.methanium.veiled.game.mechanics.death.model.DeathRecord;
import net.methanium.veiled.game.mechanics.death.model.DeathRequest;
import net.methanium.veiled.game.mechanics.death.model.DeathSource;
import net.methanium.veiled.game.mechanics.death.model.AttackKind;
import net.methanium.veiled.game.mechanics.event.GameEvent;
import net.methanium.veiled.game.mechanics.event.GameEvents;
import net.methanium.veiled.game.content.core.CoreStatuses;
import net.methanium.veiled.game.mechanics.action.effect.status.StatusApplication;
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
    void impSuccessionTransformsLivingAccompliceBelowTheScarletThreshold() {
        var session = TestSessionFactory.create(4);
        assignDefaults(session);
        var imp = session.players().getFirst();
        var poisoner = session.players().get(1);
        assign(session, imp, "imp", "imp_succession");
        assign(session, poisoner, "poisoner");
        var deaths = session.deaths().resolve(List.of(selfKillRequest(imp, "imp_kill")));
        session.resolveEvents(GameEvents.forDeaths(deaths));
        assertEquals(3, deaths.getFirst().livingAfterBatch());
        assertEquals("imp", poisoner.role().definition().id());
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
    void scarletThresholdUsesSurvivorsOfTheWholeDeathBatch() {
        for (int startingPlayers : List.of(6, 7)) {
            var session = shabalothAndScarlet(startingPlayers);
            var instigator = session.players().getFirst();
            var scarlet = session.players().get(1);
            var otherVictim = session.players().get(2);
            int previousGeneration = scarlet.roleGeneration();
            long previousLifeRevision = instigator.lifeRevision();

            var deaths = session.deaths().resolve(List.of(
                normalDeathRequest(instigator), normalDeathRequest(otherVictim)));
            int survivors = startingPlayers - 2;
            assertEquals(2, deaths.size());
            assertTrue(deaths.stream().allMatch(death ->
                death.livingBeforeBatch() == startingPlayers
                && death.livingAfterBatch() == survivors
                && death.batchId() == deaths.getFirst().batchId()));
            assertEquals(previousLifeRevision + 1, instigator.lifeRevision());

            session.resolveEvents(
                GameEvents.forDeaths(deaths));
            assertTrue(session.resolution().stable());
            var successionFacts = session.ledger().timeline().stream()
                .filter(fact -> fact.value()
                    instanceof net.methanium.veiled.game.history.role.SuccessionRecord record
                    && record.source().equals(new net.methanium.veiled.game.history.role.SuccessionRecord.Ability("scarlet_woman_change")))
                .toList();

            if (survivors == 4) {
                assertEquals("scarlet_woman", scarlet.role().definition().id());
                assertEquals(previousGeneration, scarlet.roleGeneration());
                assertTrue(session.ledger().roleChanges().isEmpty());
                assertTrue(successionFacts.isEmpty());
                continue;
            }

            assertEquals(5, survivors);
            assertEquals("shabaloth", scarlet.role().definition().id());
            assertEquals(previousGeneration + 1, scarlet.roleGeneration());
            assertEquals(1, successionFacts.size());
            var successionFact = successionFacts.getFirst();
            var succession = (net.methanium.veiled.game.history.role.SuccessionRecord)
                successionFact.value();
            var instigatorDeath = deaths.stream()
                .filter(death -> death.victim().equals(instigator.id()))
                .findFirst().orElseThrow();
            assertEquals(instigatorDeath, succession.triggeringDeath());
            assertEquals("scarlet_woman", succession.successorBefore().actualRoleId());
            assertEquals("shabaloth", succession.successorAfter().actualRoleId());
            assertEquals(previousGeneration + 1,
                succession.successorAfter().roleGeneration());

            var deathFact = session.ledger().timeline().stream()
                .filter(fact -> fact.value().equals(instigatorDeath))
                .findFirst().orElseThrow();
            var causeFact = session.ledger().timeline().stream()
                .filter(fact -> fact.value()
                    instanceof net.methanium.veiled.game.history.role.RoleChangeCauseRecord cause
                    && cause.player().equals(scarlet.id())
                    && cause.sourceAbilityId().equals("scarlet_woman_change"))
                .findFirst().orElseThrow();
            assertTrue(succession.evidenceFactIds().contains(deathFact.id()));
            assertTrue(succession.evidenceFactIds().contains(causeFact.id()));
            assertTrue(deathFact.id() < causeFact.id());
            assertTrue(causeFact.id() < successionFact.id());
        }
    }

    @Test
    void potentialManScarletEligibilityRequiresFiveSurvivorsOfTheRedirectedDeath() {
        GameSession session = shabalothAndScarlet(6);
        var shabaloth = session.players().getFirst();
        assertTrue(InstigatorSuccessionRules.potentialManCanRedirectTo(session, shabaloth.id()));

        session.players().getLast().markDead();
        assertFalse(InstigatorSuccessionRules.potentialManCanRedirectTo(session, shabaloth.id()));

        assign(session, shabaloth, "imp");
        assertTrue(InstigatorSuccessionRules.potentialManCanRedirectTo(session, shabaloth.id()));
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
    void dudFirstScarletRetainsTheClaimWhilePoisonDoesNotSuppressIt() {
        for (var status : List.of(CoreStatuses.DEVOURED, CoreStatuses.POISONED)) {
            var session = shabalothAndScarlet(6);
            var instigator = session.players().getFirst();
            var first = session.players().get(1);
            var later = session.players().get(2);
            assign(session, later, "scarlet_woman", "scarlet_woman_change");
            TestSessionFactory.applyStatus(session, new StatusApplication(later.id(), first.id(), status, 1));

            session.resolveEvents(GameEvents.forDeaths(session.deaths().resolve(List.of(normalDeathRequest(instigator)))));
            assertEquals(status == CoreStatuses.DEVOURED ? "scarlet_woman" : "shabaloth", first.role().definition().id());
            assertEquals("scarlet_woman", later.role().definition().id());
        }
    }

    @Test
    void redirectedImpSettlesAgainstSurvivingScarletCandidates() {
        for (boolean scarletDies : List.of(false, true)) {
            var session = shabalothAndScarlet(7);
            var imp = session.players().getFirst();
            var scarlet = session.players().get(1);
            var poisoner = session.players().get(2);
            assign(session, imp, "imp");
            assign(session, poisoner, "poisoner");
            var request = normalDeathRequest(imp).withSuccessionCause(SuccessionCause.POTENTIAL_MAN_REDIRECTION);
            var other = normalDeathRequest(scarletDies ? scarlet : session.players().getLast());

            var deaths = session.deaths().resolve(List.of(request, other));
            assertEquals(scarletDies ? "imp" : "poisoner", poisoner.role().definition().id());
            assertEquals("scarlet_woman", scarlet.role().definition().id());
            session.resolveEvents(GameEvents.forDeaths(deaths));
            assertEquals(scarletDies ? "scarlet_woman" : "imp", scarlet.role().definition().id());
        }
    }

    @Test
    void redirectedImpRecordsSuccessionBeforeDispatchWithOneSeededSuccessorDraw() {
        long seed = 1;
        var expectedRandom = new GameRandom(RandomDomain.NIGHT_RESOLUTION.seed(seed));
        assertEquals(10, expectedRandom.betweenInclusive(0, 11));
        assertEquals(0, expectedRandom.betweenInclusive(0, 0));
        int successorIndex = expectedRandom.betweenInclusive(2, 3);
        long nextRandom = expectedRandom.nextLong();

        var session = TestSessionFactory.createConfiguredRoles(seed, TestSessionFactory.fastConfig().build(),
            java.util.Set.of(), "imp", "potential_man_villager", "poisoner", "baron", "washerwoman");
        SessionTestAccess.beginLaterNight(session, 0);
        var imp = session.players().getFirst();
        var potentialMan = session.players().get(1);
        var successor = session.players().get(successorIndex);
        var observed = new java.util.ArrayList<String>();
        var template = session.content().ability("scarlet_woman_change");
        var watcher = AbilityDefinition.builder("observe_redirected_succession")
            .text("", "")
            .trigger(AbilityTrigger.ON_ROLE_CHANGE,
                (match, owner, ability, event) -> event instanceof GameEvent.RoleChanged change
                    && change.player().equals(successor.id()))
            .input(template.input()).lifecycle(template.lifecycle())
            .effect((context, intent, out) -> {
                observed.add(successor.role().definition().id());
                return true;
            }).build();
        PlayerTestAccess.addAbility(potentialMan, session.newAbilityInstance(potentialMan, watcher));
        var original = normalDeathRequest(potentialMan);
        var deaths = session.deaths().resolve(List.of(new DeathRequest(
            original.victim(), original.cause(), original.sources(), true)));
        assertEquals(imp.id(), deaths.getFirst().victim());
        assertTrue(potentialMan.alive());
        assertEquals("imp", successor.role().definition().id());
        assertEquals(nextRandom, session.random().nextLong());

        var successionFact = session.ledger().facts(SuccessionRecord.class).getFirst();
        var succession = successionFact.value();
        var source = (SuccessionRecord.PotentialManRedirection) succession.source();
        assertEquals(potentialMan.id(), source.redirectedPlayer().player());
        assertEquals(imp.id(), succession.predecessor().player());
        assertEquals(successor.id(), succession.successorAfter().player());
        assertEquals(deaths.getFirst(), succession.triggeringDeath());
        var evidence = session.ledger().timeline().stream()
            .filter(fact -> succession.evidenceFactIds().contains(fact.id())).toList();
        assertEquals(3, evidence.size());
        assertEquals(source.redirectFactId(), evidence.getFirst().id());
        assertEquals(deaths.getFirst(), evidence.get(1).value());
        assertEquals(successor.id(), ((RoleChangeRecord) evidence.getLast().value()).player());
        assertTrue(evidence.getLast().id() < successionFact.id());
        assertTrue(observed.isEmpty());
        session.resolveEvents(GameEvents.forDeaths(deaths));
        assertEquals(List.of("imp"), observed);
        session.resolveEvents(GameEvents.forDeaths(session.deaths().resolve(List.of(normalDeathRequest(successor)))));
        long evaluatedAfter = session.ledger().latestFactId();
        var decision = session.winConditions().evaluateDetailed(java.util.Set.of()).decision().orElseThrow();
        var story = new net.methanium.veiled.presentation.recap.VictoryStoryProjector().project(decision, evaluatedAfter + 1,
            new net.methanium.veiled.presentation.recap.RecapFactIndex(session.ledger().timeline()), evaluatedAfter);
        assertTrue(story.contributions().stream().anyMatch(contribution -> contribution.eventId() == successionFact.id()
            && contribution.presentationId().equals("redirected_succession")));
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
        PlayerTestAccess.setRole(player, new RoleInstance(RoleRegistry.get(roleId)));
        for (String abilityId : abilityIds) PlayerTestAccess.addAbility(player, new AbilityInstance(AbilityRegistry.get(abilityId)));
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
