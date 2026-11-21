package net.methanium.veiled.game.participant;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.session.state.SessionTestAccess;
import net.methanium.veiled.game.fixtures.EngineTestHost;
import net.methanium.veiled.game.fixtures.TestSessionFactory;

import net.methanium.veiled.server.runtime.*;

import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityNature;
import net.methanium.veiled.game.mechanics.ability.definition.AutomaticPassPolicy;
import net.methanium.veiled.game.content.role.transition.policy.AcquisitionDescriptor.Kind;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.game.participant.admin.*;
import net.methanium.veiled.game.history.action.AdminDecisionAccepted;
import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.transition.*;
import net.methanium.veiled.game.content.role.setup.*;
import net.methanium.veiled.game.content.role.roster.model.*;
import net.methanium.veiled.game.content.role.roster.search.*;
import net.methanium.veiled.game.content.role.roster.calibration.*;
import net.methanium.veiled.game.session.error.GameRuleException;

class AdminInterventionTest {
    private final AdminActor administrator = new AdminActor(null, "console");

    @Test void answeredNightInputDoesNotParseOrPublishAgain() {
        var fixture = monkDecision();
        var session = fixture.session();
        var player = session.players().getFirst();
        var ability = fixture.ability();
        var pending = session.adminDecisions().pending(player.id()).getFirst();
        var target = new AbilityTarget.PlayerTarget(session.players().get(1).id());
        assertTrue(session.adminDecisions().choose(administrator, player.id(), pending.token(), () -> target).changed());
        var host = (EngineTestHost) session.host();
        int publications = host.publications.size();
        int facts = session.ledger().timeline().size();
        assertEquals(AdminResult.Code.UNCHANGED, session.adminDecisions().choose(administrator, player.id(), pending.token(),
            () -> { fail("An answered decision must not parse its replacement"); return null; }).code());
        assertEquals(facts, session.ledger().timeline().size());
        assertEquals(publications, host.publications.size());
        assertEquals(target, session.actions().selectedTarget(player.id(), ability.instanceId()));
    }

    @Test void tokenCannotFollowAnAbilityIntoAnotherNight() {
        var session = TestSessionFactory.createConfiguredRoles("monk", "imp", "saint");
        var player = session.players().getFirst();
        player.abilities().add(new AbilityInstance(session.content().ability("monk_protect")));
        SessionTestAccess.beginLaterNight(session, 0);
        var token = session.adminDecisions().pending(player.id()).getFirst().token();
        SessionTestAccess.beginLaterNight(session, 0);
        assertThrows(GameRuleException.class, () -> session.adminDecisions().recover(administrator, player.id(), token));
        assertTrue(session.ledger().timeline().stream().noneMatch(fact -> fact.value() instanceof AdminDecisionAccepted));
    }

    @Test void selectedPoChargeIsNotMissingInput() {
        var session = TestSessionFactory.createConfiguredRoles("po", "monk", "saint");
        var player = session.players().getFirst();
        var ability = new AbilityInstance(session.content().ability("po_kill"));
        assertEquals(AutomaticPassPolicy.DISABLED, ability.definition().automaticPassPolicy());
        player.abilities().add(ability);
        SessionTestAccess.beginLaterNight(session, 0);
        var token = session.adminDecisions().pending(player.id()).getFirst().token();
        session.selectAbility(player.id(), ability.instanceId(), new AbilityTarget.PlayerListTarget(List.of()));
        assertEquals(AdminResult.Code.UNCHANGED, session.adminDecisions().recover(administrator, player.id(), token).code());
        assertEquals(new AbilityTarget.PlayerListTarget(List.of()), session.actions().selectedTarget(player.id(), ability.instanceId()));
    }

    @Test void playerCanEditAnAdministrativeNightChoice() {
        var fixture = monkDecision();
        var session = fixture.session();
        var player = session.players().getFirst();
        var ability = fixture.ability();
        var pending = session.adminDecisions().pending(player.id()).getFirst();
        session.adminDecisions().choose(administrator, player.id(), pending.token(),
            () -> new AbilityTarget.PlayerTarget(session.players().get(1).id()));
        assertTrue(session.adminDecisionProvenance().factId(pending.descriptor().reference()).isPresent());
        session.selectAbility(player.id(), ability.instanceId(), new AbilityTarget.PlayerTarget(session.players().get(2).id()));
        assertTrue(session.adminDecisionProvenance().factId(pending.descriptor().reference()).isEmpty());
        assertEquals(1, session.ledger().timeline().stream().filter(fact -> fact.value() instanceof AdminDecisionAccepted).count());
    }

    private static net.methanium.veiled.game.session.state.GameSession freeDaySession() {
        var session = TestSessionFactory.createConfiguredRoles("monk", "imp", "saint");
        SessionTestAccess.beginFreeDay(session, 0);
        return session;
    }

    private static net.methanium.veiled.game.session.state.GameSession longFreeDaySession() {
        var config = TestSessionFactory.fastConfig();
        config.freeDayTicks = 200;
        var session = TestSessionFactory.createConfiguredRoles(config.build(), "monk", "imp", "saint");
        SessionTestAccess.beginFreeDay(session, 0);
        return session;
    }

    private static MonkDecision monkDecision() {
        var session = TestSessionFactory.createConfiguredRoles("monk", "imp", "saint");
        var player = session.players().getFirst();
        var ability = new AbilityInstance(session.content().ability("monk_protect"));
        player.abilities().add(ability);
        SessionTestAccess.beginLaterNight(session, 0);
        return new MonkDecision(session, ability);
    }

    private record MonkDecision(net.methanium.veiled.game.session.state.GameSession session, AbilityInstance ability) {}

    @Test void pauseFreezesDeadlinesAndRejectsPlayerInputButAllowsTimeExtension() {
        var session = longFreeDaySession();
        assertTrue(session.setPaused(true, 10, administrator).changed());
        long remaining = session.phaseTicksRemaining();
        session.tick(10000);
        assertEquals(10, session.currentTick());
        assertEquals(remaining, session.phaseTicksRemaining());
        assertThrows(GameRuleException.class, () -> session.callEarlyEnd(session.players().getFirst().id()));
        assertTrue(session.extendDiscussion(20, administrator).changed());
        assertEquals(remaining + 20, session.phaseTicksRemaining());
        assertTrue(session.setPaused(false, 10000, administrator).changed());
        session.tick(10001);
        assertEquals(11, session.currentTick());
        assertEquals(remaining + 19, session.phaseTicksRemaining());
    }

    @Test void roleChangePreservesStartingRoleAndEffectiveTeamAndIsIdempotent() {
        var session = freeDaySession();
        var player = session.players().getFirst();
        var starting = player.role().startingDefinition();
        assertTrue(session.adminRoles().set(player.id(), "poisoner", TeamPolicy.KEEP_EFFECTIVE, administrator, "test").changed());
        assertEquals(Team.GOOD, player.effectiveTeam());
        assertSame(starting, player.role().startingDefinition());
        int generation = player.roleGeneration();
        var abilities = List.copyOf(player.abilities());
        assertEquals(AdminResult.Code.UNCHANGED,
            session.adminRoles().set(player.id(), "poisoner", TeamPolicy.ROLE_DEFAULT, administrator, "test").code());
        assertEquals(generation, player.roleGeneration());
        assertEquals(abilities, player.abilities());
        assertEquals(Team.GOOD, player.effectiveTeam());
        assertEquals(1, session.ledger().timeline().stream().filter(fact -> fact.value() instanceof AdminRoleChangeRecord).count());
    }

    @Test void missingAcquisitionPrerequisiteLeavesIdentityAndHistoryAlone() {
        var session = TestSessionFactory.createConfiguredRoles(TestSessionFactory.fastConfig().build(), java.util.Set.of("good_twin"),
            "monk", "imp", "saint");
        SessionTestAccess.beginFreeDay(session, 0);
        var player = session.players().getFirst();
        var identity = player.role();
        int count = session.ledger().timeline().size();
        assertEquals(AdminResult.Code.UNAVAILABLE,
            session.adminRoles().set(player.id(), "good_twin", TeamPolicy.ROLE_DEFAULT, administrator, "test").code());
        assertSame(identity, player.role());
        assertEquals(count, session.ledger().timeline().size());
    }

    @Test void startInformationAcquisitionIsDetachedAndDeliveredOnce() {
        var session = freeDaySession();
        var player = session.players().getFirst();
        var identity = player.role();
        int facts = session.ledger().timeline().size();
        var plan = session.roleAcquisitions().prepare(player.id(), session.content().role("washerwoman"), TeamPolicy.ROLE_DEFAULT);
        assertSame(identity, player.role());
        assertEquals(facts, session.ledger().timeline().size());
        assertFalse(plan.information().isEmpty());
        assertTrue(session.adminRoles().set(player.id(), "washerwoman", TeamPolicy.ROLE_DEFAULT, administrator, "test").changed());
        assertTrue(player.abilities().stream().filter(ability -> ability.definition().id().equals("washerwoman_info"))
            .allMatch(ability -> ability.usesRemaining() == 0));
        int committedFacts = session.ledger().timeline().size();
        assertEquals(AdminResult.Code.UNCHANGED,
            session.adminRoles().set(player.id(), "washerwoman", TeamPolicy.ROLE_DEFAULT, administrator, "test").code());
        assertEquals(committedFacts, session.ledger().timeline().size());
    }

    @Test void acquiringEvilTwinRecordsTheNewPair() {
        var session = TestSessionFactory.createConfiguredRoles(TestSessionFactory.fastConfig().build(), java.util.Set.of("evil_twin"),
            "monk", "imp", "good_twin");
        SessionTestAccess.beginFreeDay(session, 0);
        var player = session.players().getFirst();
        assertTrue(session.adminRoles().set(player.id(), "evil_twin", TeamPolicy.ROLE_DEFAULT, administrator, "test").changed());
        assertTrue(session.ledger().timeline().stream().anyMatch(fact -> fact.value() instanceof
            net.methanium.veiled.game.content.core.roles.policies.TwinRules.TwinPair pair
                && pair.good().equals(session.players().get(2).id()) && pair.evil().equals(player.id())));
    }

    @Test void fortuneTellerAcquisitionInstallsPreparedMemory() {
        var session = freeDaySession();
        var player = session.players().getFirst();
        assertTrue(session.adminRoles().set(player.id(), "fortune_teller", TeamPolicy.ROLE_DEFAULT, administrator, "test").changed());
        assertEquals(session.players().get(2).id(), player.role().memory()
            .get(net.methanium.veiled.game.content.core.roles.state.CoreMemoryKeys.FORTUNE_RED_HERRING).orElseThrow());
    }

    @Test void stalePreparedPlanCannotReplaceANewerRole() {
        var session = TestSessionFactory.createConfiguredRoles("monk", "imp", "saint");
        var player = session.players().getFirst();
        var service = new RoleAcquisitionService(session);
        var plan = service.prepare(player.id(), session.content().role("soldier"), TeamPolicy.ROLE_DEFAULT);
        player.nextRoleGeneration();
        assertFalse(service.current(plan));
        assertThrows(IllegalStateException.class, () -> service.commit(plan));
        assertEquals("monk", player.role().definition().id());
    }

    @Test void preparedAcquisitionRejectsAnIndependentlyCommittedClaim() {
        var session = TestSessionFactory.createConfiguredRoles("monk", "imp", "saint");
        var player = session.players().getFirst();
        var acquisitions = session.roleAcquisitions();
        var plan = acquisitions.prepare(player.id(), session.content().role("imp"), TeamPolicy.ROLE_DEFAULT);
        assertFalse(plan.reservations().isEmpty());
        assertTrue(acquisitions.current(plan));

        session.absentGoodRoles().commitAll(plan.reservations());

        assertStaleAcquisition(acquisitions, plan);
        assertEquals("monk", player.role().definition().id());
    }

    @Test void hitmanPreflightRejectsAnEqualReplacementContract() {
        var session = TestSessionFactory.createConfiguredRoles("monk", "imp", "saint");
        var player = session.players().getFirst();
        var key = net.methanium.veiled.game.content.core.roles.state.CoreMemoryKeys.HITMAN_CONTRACT;
        var contract = new net.methanium.veiled.game.content.core.roles.state.HitmanContract(List.of("monk"), java.util.Set.of());
        session.memory().set(key, contract);
        var acquisitions = session.roleAcquisitions();
        var request = new RoleAcquisitionService.AcquisitionRequest(Kind.NATURAL, TeamPolicy.ROLE_DEFAULT, null);
        var plan = acquisitions.prepare(player.id(), session.content().role("hitman"), request);
        assertTrue(acquisitions.current(plan));

        var replacement = new net.methanium.veiled.game.content.core.roles.state.HitmanContract(List.of("monk"), java.util.Set.of());
        assertEquals(contract, replacement);
        session.memory().set(key, replacement);

        assertStaleAcquisition(acquisitions, plan);
        assertSame(replacement, session.memory().get(key).orElseThrow());
    }

    @Test void prosecutorAcquisitionPreservesSharedTargetAndDeliversInformation() {
        var session = TestSessionFactory.createConfiguredRoles(TestSessionFactory.fastConfig().build(),
            java.util.Set.of("prosecutor"), "monk", "imp", "saint");
        SessionTestAccess.beginFreeDay(session, 0);
        var player = session.players().getFirst();
        UUID target = session.players().get(2).id();
        session.memory().set(net.methanium.veiled.game.content.core.roles.state.CoreMemoryKeys.PROSECUTOR_TARGET, target);
        assertTrue(session.adminRoles().set(player.id(), "prosecutor", TeamPolicy.ROLE_DEFAULT, administrator, "test").changed());
        assertEquals(target, session.memory().get(net.methanium.veiled.game.content.core.roles.state.CoreMemoryKeys.PROSECUTOR_TARGET).orElseThrow());
        assertTrue(player.knowledge().entries().stream().anyMatch(entry -> entry.source().equals("prosecutor_target")
            && target.equals(entry.value().player())));
    }

    @Test void lunaticAcquisitionInstallsInertAbilitiesAndAnObserverBinding() {
        var session = TestSessionFactory.createConfiguredRoles(TestSessionFactory.fastConfig().build(),
            java.util.Set.of("lunatic"), "monk", "imp", "saint");
        session.absentGoodRoles().reserveSafeClaims(net.methanium.veiled.game.content.core.roles.policies.CoreRoleParameters.INSTIGATOR_SAFE_CLAIM_COUNT,
            session.content().role("imp"));
        SessionTestAccess.beginFreeDay(session, 0);
        var player = session.players().getFirst();
        assertTrue(session.adminRoles().set(player.id(), "lunatic", TeamPolicy.ROLE_DEFAULT, administrator, "test").changed());
        assertEquals("lunatic", player.role().definition().id());
        assertEquals("imp", player.role().apparentDefinition().id());
        assertFalse(player.abilities().isEmpty());
        assertTrue(player.abilities().stream().allMatch(ability -> ability.nature() == AbilityNature.APPARENT));
        assertNotNull(session.apparentRoles().state(player.id()));
        assertTrue(session.ledger().timeline().stream().anyMatch(fact -> fact.value()
            instanceof net.methanium.veiled.game.knowledge.information.lunatic.LunaticObservationService.BindingCreated));
    }

    @Test void apparentTransformationKeepsItsExplicitIdentityAndObserver() {
        var session = apparentTransformationSession();
        var player = session.players().getFirst();
        var observer = session.players().get(1);
        var appearance = session.content().role("po");

        session.roles().transform(player.id(), session.content().role("lunatic"), appearance);

        assertEquals("monk", player.role().startingDefinition().id());
        assertEquals("lunatic", player.role().definition().id());
        assertSame(appearance, player.role().apparentDefinition());
        assertTrue(player.abilities().stream().anyMatch(ability ->
            ability.nature() == AbilityNature.APPARENT && ability.definition().id().equals("po_kill")));
        assertTrue(session.ledger().timeline().stream().anyMatch(fact -> fact.value()
            instanceof net.methanium.veiled.game.knowledge.information.lunatic.LunaticObservationService.BindingCreated created
                && created.binding().observerPlayerId().equals(observer.id())));
    }

    @Test void apparentPreflightCannotCommitAfterTheObserverLifeChanges() {
        var session = apparentTransformationSession();
        var player = session.players().getFirst();
        var acquisitions = session.roleAcquisitions();
        var request = new RoleAcquisitionService.AcquisitionRequest(Kind.APPARENT, TeamPolicy.ROLE_DEFAULT,
            session.content().role("po"));
        long fact = session.ledger().latestFactId();
        var plan = acquisitions.prepare(player.id(), session.content().role("lunatic"), request);
        assertEquals(fact, session.ledger().latestFactId());
        assertEquals("monk", player.role().definition().id());

        session.players().get(1).markDead();

        assertStaleAcquisition(acquisitions, plan);
        assertEquals("monk", player.role().definition().id());
        assertEquals(fact, session.ledger().latestFactId());
    }

    private static void assertStaleAcquisition(RoleAcquisitionService acquisitions, RoleAcquisitionService.Plan plan) {
        assertFalse(acquisitions.current(plan));
        assertThrows(IllegalStateException.class, () -> acquisitions.commit(plan));
    }

    private static GameSession apparentTransformationSession() {
        var session = TestSessionFactory.createConfiguredRoles(TestSessionFactory.fastConfig().build(),
            java.util.Set.of("lunatic", "po"), "monk", "imp", "saint");
        SessionTestAccess.beginFreeDay(session, 0);
        return session;
    }

    @Test void pausedPublicAndPrivateViewsRoundTripWithoutLosingTheirRevision() {
        var session = longFreeDaySession();
        session.setPaused(true, 0, administrator);
        var service = new net.methanium.veiled.network.projection.gameplay.PlayerViewService();
        var ready = service.buildPublic(session, 3);
        session.resolution().failEvaluation(new IllegalStateException("private evaluation detail"));
        var shared = service.buildPublic(session, 3);
        assertFalse(ready.sameContent(shared));
        assertNotNull(shared.progress().incidentId());
        assertEquals(net.methanium.veiled.game.mechanics.resolution.PublicResolutionProgress.State.FAILED,
            shared.progress().state());
        var own = service.buildPrivate(session, session.players().getFirst().id(), 4, shared);
        var combined = own.combine(shared);
        assertTrue(combined.paused());
        assertEquals(shared.progress(), combined.progress());
        var buffer = new net.minecraft.network.RegistryFriendlyByteBuf(io.netty.buffer.Unpooled.buffer(), net.minecraft.core.RegistryAccess.EMPTY);
        try {
            var publicCodec = net.methanium.veiled.network.payload.match.PublicMatchViewPayload.CODEC;
            var privateCodec = net.methanium.veiled.network.payload.match.PrivatePlayerViewPayload.CODEC;
            publicCodec.encode(buffer, new net.methanium.veiled.network.payload.match.PublicMatchViewPayload(shared));
            var decodedShared = publicCodec.decode(buffer).view();
            assertEquals(shared, decodedShared);
            privateCodec.encode(buffer, new net.methanium.veiled.network.payload.match.PrivatePlayerViewPayload(own));
            assertEquals(combined, privateCodec.decode(buffer).view().combine(decodedShared));
        } finally { buffer.release(); }
        var sampled = new net.methanium.veiled.network.view.gameplay.publicview.MatchClockView(shared).applyTo(shared);
        assertTrue(sampled.paused());
        assertEquals(shared.progress(), sampled.progress());
    }
}
