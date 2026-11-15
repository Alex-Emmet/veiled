package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.game.admin.*;
import net.methanium.veiled.game.ability.*;
import net.methanium.veiled.game.history.AdminDecisionAccepted;
import net.methanium.veiled.game.role.*;
import net.methanium.veiled.server.GameRuleException;

class AdminInterventionTest {
    private final AdminActor administrator = new AdminActor(null, "console");

    @Test void answeredNightInputDoesNotParseOrPublishAgain() {
        var session = TestSessionFactory.createConfiguredRoles("monk", "imp", "saint");
        var player = session.players().getFirst();
        var ability = new AbilityInstance(session.content().ability("monk_protect"));
        player.abilities().add(ability);
        session.beginLaterNightForTesting(0);
        var pending = session.adminDecisions().pending(player.id()).getFirst();
        var target = new AbilityTarget.PlayerTarget(session.players().get(1).id());
        assertTrue(session.adminDecisions().choose(administrator, player.id(), pending.token(), () -> target).changed());
        var host = (FakeMatchHost) session.host();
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
        session.beginLaterNightForTesting(0);
        var token = session.adminDecisions().pending(player.id()).getFirst().token();
        session.beginLaterNightForTesting(0);
        assertThrows(GameRuleException.class, () -> session.adminDecisions().recover(administrator, player.id(), token));
        assertTrue(session.ledger().timeline().stream().noneMatch(fact -> fact.value() instanceof AdminDecisionAccepted));
    }

    @Test void selectedPoChargeIsNotMissingInput() {
        var session = TestSessionFactory.createConfiguredRoles("po", "monk", "saint");
        var player = session.players().getFirst();
        var ability = new AbilityInstance(session.content().ability("po_kill"));
        player.abilities().add(ability);
        session.beginLaterNightForTesting(0);
        var token = session.adminDecisions().pending(player.id()).getFirst().token();
        session.selectAbility(player.id(), ability.instanceId(), new AbilityTarget.PlayerListTarget(List.of()));
        assertEquals(AdminResult.Code.UNCHANGED, session.adminDecisions().recover(administrator, player.id(), token).code());
        assertEquals(new AbilityTarget.PlayerListTarget(List.of()), session.actions().selectedTarget(player.id(), ability.instanceId()));
    }

    @Test void playerCanEditAnAdministrativeNightChoice() {
        var session = TestSessionFactory.createConfiguredRoles("monk", "imp", "saint");
        var player = session.players().getFirst();
        var ability = new AbilityInstance(session.content().ability("monk_protect"));
        player.abilities().add(ability);
        session.beginLaterNightForTesting(0);
        var pending = session.adminDecisions().pending(player.id()).getFirst();
        session.adminDecisions().choose(administrator, player.id(), pending.token(),
            () -> new AbilityTarget.PlayerTarget(session.players().get(1).id()));
        assertTrue(session.adminDecisionProvenance().factId(pending.descriptor().reference()).isPresent());
        session.selectAbility(player.id(), ability.instanceId(), new AbilityTarget.PlayerTarget(session.players().get(2).id()));
        assertTrue(session.adminDecisionProvenance().factId(pending.descriptor().reference()).isEmpty());
        assertEquals(1, session.ledger().timeline().stream().filter(fact -> fact.value() instanceof AdminDecisionAccepted).count());
    }

    @Test void pauseFreezesDeadlinesAndRejectsPlayerInputButAllowsTimeExtension() {
        var config = TestSessionFactory.fastConfig();
        config.freeDayTicks = 200;
        var session = TestSessionFactory.createConfiguredRoles(config.build(), "monk", "imp", "saint");
        session.beginFreeDayForTesting(0);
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
        var session = TestSessionFactory.createConfiguredRoles("monk", "imp", "saint");
        session.beginFreeDayForTesting(0);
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
        session.beginFreeDayForTesting(0);
        var player = session.players().getFirst();
        var identity = player.role();
        int count = session.ledger().timeline().size();
        assertEquals(AdminResult.Code.UNAVAILABLE,
            session.adminRoles().set(player.id(), "good_twin", TeamPolicy.ROLE_DEFAULT, administrator, "test").code());
        assertSame(identity, player.role());
        assertEquals(count, session.ledger().timeline().size());
    }

    @Test void startInformationAcquisitionIsDetachedAndDeliveredOnce() {
        var session = TestSessionFactory.createConfiguredRoles("monk", "imp", "saint");
        session.beginFreeDayForTesting(0);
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
        session.beginFreeDayForTesting(0);
        var player = session.players().getFirst();
        assertTrue(session.adminRoles().set(player.id(), "evil_twin", TeamPolicy.ROLE_DEFAULT, administrator, "test").changed());
        assertTrue(session.ledger().timeline().stream().anyMatch(fact -> fact.value() instanceof
            net.methanium.veiled.game.core.CoreProposedRoleRules.TwinPair pair
                && pair.good().equals(session.players().get(2).id()) && pair.evil().equals(player.id())));
    }

    @Test void fortuneTellerAcquisitionInstallsPreparedMemory() {
        var session = TestSessionFactory.createConfiguredRoles("monk", "imp", "saint");
        session.beginFreeDayForTesting(0);
        var player = session.players().getFirst();
        assertTrue(session.adminRoles().set(player.id(), "fortune_teller", TeamPolicy.ROLE_DEFAULT, administrator, "test").changed());
        assertEquals(session.players().get(2).id(), player.role().memory()
            .get(net.methanium.veiled.game.core.CoreMemoryKeys.FORTUNE_RED_HERRING).orElseThrow());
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

    @Test void prosecutorAcquisitionPreservesSharedTargetAndDeliversInformation() {
        var session = TestSessionFactory.createConfiguredRoles(TestSessionFactory.fastConfig().build(),
            java.util.Set.of("prosecutor"), "monk", "imp", "saint");
        session.beginFreeDayForTesting(0);
        var player = session.players().getFirst();
        UUID target = session.players().get(2).id();
        session.memory().set(net.methanium.veiled.game.core.CoreMemoryKeys.PROSECUTOR_TARGET, target);
        assertTrue(session.adminRoles().set(player.id(), "prosecutor", TeamPolicy.ROLE_DEFAULT, administrator, "test").changed());
        assertEquals(target, session.memory().get(net.methanium.veiled.game.core.CoreMemoryKeys.PROSECUTOR_TARGET).orElseThrow());
        assertTrue(player.knowledge().entries().stream().anyMatch(entry -> entry.source().equals("prosecutor_target")
            && target.equals(entry.value().player())));
    }

    @Test void lunaticAcquisitionInstallsInertAbilitiesAndAnObserverBinding() {
        var session = TestSessionFactory.createConfiguredRoles(TestSessionFactory.fastConfig().build(),
            java.util.Set.of("lunatic"), "monk", "imp", "saint");
        session.absentGoodRoles().reserveSafeClaims(net.methanium.veiled.game.core.CoreRoleParameters.INSTIGATOR_SAFE_CLAIM_COUNT,
            session.content().role("imp"));
        session.beginFreeDayForTesting(0);
        var player = session.players().getFirst();
        assertTrue(session.adminRoles().set(player.id(), "lunatic", TeamPolicy.ROLE_DEFAULT, administrator, "test").changed());
        assertEquals("lunatic", player.role().definition().id());
        assertEquals("imp", player.role().apparentDefinition().id());
        assertFalse(player.abilities().isEmpty());
        assertTrue(player.abilities().stream().allMatch(ability -> ability.nature() == AbilityNature.APPARENT));
        assertNotNull(session.apparentRoles().state(player.id()));
        assertTrue(session.ledger().timeline().stream().anyMatch(fact -> fact.value()
            instanceof net.methanium.veiled.game.information.lunatic.LunaticObservationService.BindingCreated));
    }

    @Test void pausedPublicAndPrivateViewsRoundTripWithoutLosingTheirRevision() {
        var config = TestSessionFactory.fastConfig();
        config.freeDayTicks = 200;
        var session = TestSessionFactory.createConfiguredRoles(config.build(), "monk", "imp", "saint");
        session.beginFreeDayForTesting(0);
        session.setPaused(true, 0, administrator);
        var service = new net.methanium.veiled.network.PlayerViewService();
        var shared = service.buildPublic(session, 3);
        var combined = service.buildPrivate(session, session.players().getFirst().id(), 4, shared).combine(shared);
        assertTrue(combined.paused());
        var buffer = new net.minecraft.network.RegistryFriendlyByteBuf(io.netty.buffer.Unpooled.buffer(), net.minecraft.core.RegistryAccess.EMPTY);
        try {
            net.methanium.veiled.network.PlayerGameViewCodec.PUBLIC_CODEC.encode(buffer, shared);
            assertEquals(shared, net.methanium.veiled.network.PlayerGameViewCodec.PUBLIC_CODEC.decode(buffer));
            net.methanium.veiled.network.PlayerGameViewCodec.CODEC.encode(buffer, combined);
            assertEquals(combined, net.methanium.veiled.network.PlayerGameViewCodec.CODEC.decode(buffer));
        } finally { buffer.release(); }
        assertTrue(new net.methanium.veiled.network.view.MatchClockView(shared).applyTo(shared).paused());
    }
}
