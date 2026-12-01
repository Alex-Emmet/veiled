package net.methanium.veiled.game.information;

import net.methanium.veiled.game.participant.player.PlayerTestAccess;
import net.methanium.veiled.game.mechanics.action.NightAdmissionTestAccess;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.session.state.SessionTestAccess;
import net.methanium.veiled.game.fixtures.ExpandedRoleTestSupport;

import net.methanium.veiled.server.runtime.*;

import net.methanium.veiled.game.mechanics.ability.definition.AbilityNature;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;

import static net.methanium.veiled.game.fixtures.ExpandedRoleTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.game.mechanics.action.night.NightDecisionState;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.network.*;
import net.methanium.veiled.network.codec.cartography.*;
import net.methanium.veiled.network.codec.common.*;
import net.methanium.veiled.network.codec.gameplay.*;
import net.methanium.veiled.network.codec.reference.*;
import net.methanium.veiled.network.codec.setup.*;
import net.methanium.veiled.network.payload.gameplay.action.*;
import net.methanium.veiled.network.payload.gameplay.feedback.*;
import net.methanium.veiled.network.payload.gameplay.meeting.*;
import net.methanium.veiled.network.payload.gameplay.shop.*;
import net.methanium.veiled.network.payload.gameplay.spatial.*;
import net.methanium.veiled.network.payload.setup.map.*;
import net.methanium.veiled.network.payload.setup.room.*;
import net.methanium.veiled.network.payload.setup.roster.*;
import net.methanium.veiled.network.payload.setup.settings.*;
import net.methanium.veiled.network.payload.setup.snapshot.*;
import net.methanium.veiled.network.projection.gameplay.*;
import net.methanium.veiled.network.projection.reference.*;
import net.methanium.veiled.network.receiver.documents.*;
import net.methanium.veiled.network.receiver.gameplay.*;
import net.methanium.veiled.network.receiver.inventory.*;
import net.methanium.veiled.network.receiver.mapeditor.*;
import net.methanium.veiled.network.receiver.photography.*;
import net.methanium.veiled.network.receiver.setup.*;
import net.methanium.veiled.network.receiver.spatial.*;
import net.methanium.veiled.network.view.gameplay.*;
import net.methanium.veiled.network.view.gameplay.publicview.*;
import net.methanium.veiled.network.view.gameplay.participant.*;
import net.methanium.veiled.network.view.setup.settings.*;
import net.methanium.veiled.network.view.setup.roster.*;
import net.methanium.veiled.network.view.setup.room.*;
import net.methanium.veiled.network.view.cartography.*;
import net.methanium.veiled.network.view.reference.*;
import net.methanium.veiled.network.view.recap.*;
import net.methanium.veiled.game.session.error.GameRuleException;

class LunaticObservationTest {
    private void selectSnakeNight(GameSession session) {
        select(session, 0, "snake_charmer_choose", 1);
        select(session, 1, "imp_kill", 5);
        select(session, 4, "monk_protect", 6);
        session.forceCloseNightSelection();
    }

    private GameSession fixture() {
        var session = session("lunatic", "imp", "snake_charmer", "poisoner", "monk", "soldier", "chef");
        session.selectedRoles().presentLunatic(session.players().getFirst(), "imp");
        SessionTestAccess.beginLunaticNight(session);
        return session;
    }

    private void select(GameSession session, int actor, String ability, int target) {
        var player = session.players().get(actor);
        session.selectAbility(player.id(), ability(player, ability).instanceId(), target(session, target));
    }

    private PlayerGameView view(GameSession session, int actor) {
        return new PlayerViewService().build(session, session.players().get(actor).id());
    }

    private void assertMatrix(GameSession session) {
        var l1 = session.players().get(0).id();
        var d = session.players().get(1).id();
        var s = session.players().get(2).id();
        assertEquals(List.of(l1), view(session, 1).roleState().observedLunaticDecisions().stream().map(LunaticDecisionView::sourcePlayer).toList());
        assertEquals(List.of(d), view(session, 2).roleState().observedLunaticDecisions().stream().map(LunaticDecisionView::sourcePlayer).toList());
        assertEquals(Set.of(l1), Set.copyOf(view(session, 1).roleState().knownLunaticPlayers()));
        for (int actor : List.of(2, 3)) assertEquals(Set.of(l1, d), Set.copyOf(view(session, actor).roleState().knownLunaticPlayers()));
        for (int actor : List.of(0, 3, 4, 5, 6)) assertTrue(view(session, actor).roleState().observedLunaticDecisions().isEmpty());
        assertTrue(view(session, 0).roleState().knownLunaticPlayers().isEmpty());
        assertFalse(view(session, 1).knowledge().stream().anyMatch(entry -> entry.source().equals("lunatic_identity") && entry.subject().players().contains(d)));
        assertFalse(view(session, 2).knowledge().stream().anyMatch(entry -> entry.source().equals("lunatic_fake_kill") && entry.subject().players().contains(l1)));
        assertEquals("imp", view(session, 1).ownRole().id());
        assertEquals(Set.of(l1, session.players().get(3).id()), view(session, 0).badTeamMembers().stream()
            .map(BadTeamMemberView::playerId).collect(java.util.stream.Collectors.toSet()));
        assertNotEquals(s, d);
    }

    @Test void actualNightConversionKeepsDirectFeedsAndQueuesTheAcquiredAttackBehindProtection() {
        var session = fixture();
        var outgoing = session.players().get(1);
        var oldAbility = ability(outgoing, "imp_kill");
        var handle = view(session, 1).abilities().getFirst().instanceId();
        select(session, 0, "imp_kill", 4);
        select(session, 1, "imp_kill", 5);
        select(session, 2, "snake_charmer_choose", 1);
        select(session, 3, "poisoner_poison", 5);
        select(session, 4, "monk_protect", 6);
        session.forceCloseNightSelection();
        session.tick(1);
        session.tick(2);
        assertEquals("lunatic", outgoing.role().definition().id(), session.resolution().failure());
        assertMatrix(session);
        assertEquals(handle, view(session, 1).abilities().getFirst().instanceId());
        assertNotEquals(oldAbility.instanceId(), ClientActionHandles.forSession(session).require(session, outgoing.id(), session.round(), handle));
        assertEquals(AbilityNature.APPARENT, outgoing.abilities().getFirst().nature());
        assertEquals(3, session.ledger().abilityDecisionsInRound(session.round()).stream()
            .filter(record -> record.actor().equals(outgoing.id()) || record.actor().equals(session.players().getFirst().id())
                || record.actor().equals(session.players().get(2).id())).count());
        var prompt = session.prompts().pending().stream().filter(value -> value.player().equals(session.players().get(2).id())).findFirst().orElseThrow();
        session.answerPrompt(prompt.player(), prompt.promptId(), target(session, 6));
        assertTrue(session.players().get(6).alive());
        session.tick(3);
        assertTrue(session.players().get(6).alive(), "Acquired attack must share the protection batch");
        assertTrue(session.players().get(5).alive(), "Obsolete outgoing attack must not execute");
        for (int tick = 4; tick < 12 && session.phase() == MatchPhase.NIGHT_RESOLUTION; tick++) session.tick(tick);
        SessionTestAccess.beginLaterNight(session, 20);
        select(session, 0, "imp_kill", 4);
        select(session, 1, "imp_kill", 5);
        assertMatrix(session);
        var before = view(session, 2).roleState().observedLunaticDecisions();
        select(session, 0, "imp_kill", 6);
        assertEquals(before, view(session, 2).roleState().observedLunaticDecisions(), "No transitive forwarding");
    }

    @Test void startupShowsASeparateInstigatorAsLunaticWithoutForwardingChoices() {
        var session = session("lunatic", "imp", "shabaloth", "poisoner", "monk", "soldier", "chef");
        session.start();
        var owner = session.players().getFirst();
        var observer = net.methanium.veiled.game.content.core.roles.policies.InstigatorLeadership.startingLeader(session).orElseThrow();
        var subject = session.playersBySeat().stream().filter(player -> player != observer
            && player.role().definition().archetype() == RoleArchetype.INSTIGATOR).findFirst().orElseThrow();
        var service = session.lunaticObservations();
        assertTrue(service.knownIdentityPlayersFor(owner.id()).isEmpty());
        assertEquals(List.of(subject.id()), new PlayerViewService().build(session, owner.id()).roleState().knownLunaticPlayers());
        assertEquals(List.of(owner.id()), service.knownIdentityPlayersFor(observer.id()));
        assertEquals(List.of(owner.id()), service.knownIdentityPlayersFor(subject.id()));

        var type = net.methanium.veiled.game.knowledge.information.lunatic.LunaticPresentedIdentity.Assigned.class;
        var fact = session.ledger().facts(type).getFirst().value();
        assertEquals(observer.id(), fact.link().actionObserver());
        assertEquals(subject.id(), fact.subjectAtAssignment().player());
        assertEquals(subject.role().definition().id(), fact.subjectAtAssignment().actualRoleId());
        assertTrue(owner.knowledge().entries().stream().anyMatch(entry -> entry.source().equals("lunatic_identity")
            && entry.subject().players().equals(List.of(subject.id())) && "lunatic".equals(entry.value().roleId())));
        service.presentOtherStartingInstigatorAsLunatic();
        assertEquals(1, session.ledger().facts(type).size());
        PlayerTestAccess.nextRoleGeneration(owner);
        assertTrue(service.presentedLunaticPlayersFor(owner.id()).isEmpty());
    }

    @Test void changedInputStaysAutomaticallyConfirmedButStillAdvancesRevision() {
        var session = fixture();
        select(session, 0, "imp_kill", 4);
        select(session, 1, "imp_kill", 5);
        var observer = session.players().get(1);
        long revision = session.nightResponses().revision(observer.id());
        select(session, 0, "imp_kill", 4);
        assertEquals(revision, session.nightResponses().revision(observer.id()));
        assertTrue(session.actions().nightReady(observer.id()));
        select(session, 0, "imp_kill", 6);
        assertTrue(session.actions().nightReady(observer.id()));
        assertEquals(target(session, 5), session.actions().selectedTarget(observer.id(), ability(observer, "imp_kill").instanceId()));
        session.actions().forceResolveNightDecisions();
        long finalRevision = session.nightResponses().revision(observer.id());
        NightAdmissionTestAccess.lockAllAndSnapshot(session);
        assertEquals(finalRevision, session.nightResponses().revision(observer.id()));
        assertTrue(session.actions().nightReady(observer.id()));
    }

    @Test void withheldDeadRecipientChoicesAreNotProjectedUntilExplicitRevivalCatchup() {
        var session = fixture();
        select(session, 0, "imp_kill", 4);
        var observer = session.players().get(1);
        observer.markDead();
        select(session, 0, "imp_kill", 6);
        assertEquals(target(session, 4), view(session, 1).roleState().observedLunaticDecisions().getFirst().target().toDomain());
        session.life().revive(observer.id());
        assertEquals(target(session, 6), view(session, 1).roleState().observedLunaticDecisions().getFirst().target().toDomain());
    }

    @Test void opaqueHandlesRejectOtherPlayersOldRoundsAndObservationIds() {
        var session = fixture();
        var source = session.players().getFirst();
        var handles = ClientActionHandles.forSession(session);
        var handle = view(session, 0).abilities().getFirst().instanceId();
        assertNotEquals(source.abilities().getFirst().instanceId(), handle);
        assertThrows(GameRuleException.class, () -> handles.require(session, session.players().get(1).id(), session.round(), handle));
        assertThrows(GameRuleException.class, () -> handles.require(session, source.id(), session.round() - 1, handle));
        select(session, 0, "imp_kill", 4);
        var observation = view(session, 1).roleState().observedLunaticDecisions().getFirst().observationId();
        assertThrows(GameRuleException.class, () -> handles.require(session, session.players().get(1).id(), session.round(), observation));
        assertEquals(handle, view(session, 0).abilities().getFirst().instanceId());
    }

    @Test void everyRegisteredInstigatorHasAnExplicitInertProfile() {
        var session = fixture();
        for (var role : session.content().roles().values()) {
            if (role.archetype() != RoleArchetype.INSTIGATOR) continue;
            assertTrue(net.methanium.veiled.game.content.role.apparent.ApparentRoleProfiles.supports(role.id()), role.id());
            var lunatic = session.players().getFirst();
            session.selectedRoles().presentLunatic(lunatic, role.id());
            for (var ability : lunatic.abilities()) assertEquals(AbilityNature.APPARENT, ability.nature());
        }
    }

    @Test void hydraHandoffReplacesOnlyTheHolderBallotAndUsesCollectiveValidation() {
        var session = session("snake_charmer", "hydra", "baron", "monk", "soldier", "chef");
        var holder = session.players().get(1);
        session.memory().set(net.methanium.veiled.game.content.core.roles.state.CoreMemoryKeys.HYDRA_ACTIVE_HOLDER, holder.id());
        SessionTestAccess.beginLaterNight(session, 0);
        for (int actor : List.of(1, 2)) {
            var player = session.players().get(actor);
            var ballot = session.collectiveNightActions().viewsFor(player.id()).getFirst();
            session.selectAbility(player.id(), ballot.instanceId(), new AbilityTarget.PlayerListTarget(List.of(session.players().get(5).id())));
        }
        var oldHandle = view(session, 1).abilities().getFirst().instanceId();
        select(session, 0, "snake_charmer_choose", 1);
        select(session, 3, "monk_protect", 4);
        session.forceCloseNightSelection();
        session.tick(1);
        session.tick(2);
        assertEquals("lunatic", holder.role().definition().id(), session.resolution().failure());
        assertTrue(session.collectiveNightActions().viewsFor(holder.id()).isEmpty());
        assertEquals(oldHandle, view(session, 1).abilities().getFirst().instanceId());
        var prompt = session.prompts().pending().stream().findFirst().orElseThrow();
        assertEquals(net.methanium.veiled.game.mechanics.prompt.PromptRoute.HYDRA_HOLDER_HANDOFF, prompt.route());
        assertThrows(GameRuleException.class, () -> session.answerPrompt(prompt.player(), prompt.promptId(), target(session, 5)));
        session.answerPrompt(prompt.player(), prompt.promptId(), new AbilityTarget.PlayerListTarget(List.of(session.players().get(5).id())));
        var after = session.collectiveNightActions().lockedHydra().orElseThrow();
        assertEquals(session.players().getFirst().id(), after.hydra());
        assertFalse(after.selections().containsKey(holder.id()));
        assertEquals(Set.of(session.players().get(5).id()), after.selections().get(session.players().get(2).id()));
        assertTrue(after.unanimous());
        assertTrue(session.players().get(5).alive());
        session.tick(3);
        assertFalse(session.players().get(5).alive());
    }

    @Test void apparentPoChargesOnlyAtCommitAndPreservesSelectedEmptyTargets() {
        var session = fixture();
        var lunatic = session.players().getFirst();
        session.selectedRoles().presentLunatic(lunatic, "po");
        var kill = ability(lunatic, "po_kill");
        session.selectAbility(lunatic.id(), kill.instanceId(), new AbilityTarget.PlayerListTarget(List.of()));
        assertEquals(0, view(session, 1).roleState().observedLunaticDecisions().getFirst().target().players().size());
        assertEquals(NightDecisionState.SELECTED, view(session, 1).roleState().observedLunaticDecisions().getFirst().state());
        assertTrue(view(session, 1).roleState().observedLunaticDecisions().getFirst().killBadgeTargets().isEmpty());
        assertEquals(-2, session.apparentRoles().state(lunatic.id()).poChargeRound);
        session.actions().forceResolveNightDecisions();
        NightAdmissionTestAccess.lockAllAndSnapshot(session);
        assertEquals(session.round(), session.apparentRoles().state(lunatic.id()).poChargeRound);
        SessionTestAccess.beginLaterNight(session, 1);
        assertEquals(3, view(session, 0).abilities().getFirst().targetSpec().minimumPlayers());
        assertThrows(GameRuleException.class, () -> session.selectAbility(lunatic.id(), kill.instanceId(), new AbilityTarget.PlayerListTarget(List.of())));
        session.selectAbility(lunatic.id(), kill.instanceId(), new AbilityTarget.PlayerListTarget(List.of(
            session.players().get(4).id(), session.players().get(5).id(), session.players().get(6).id())));
        assertEquals(3, view(session, 1).roleState().observedLunaticDecisions().getFirst().killBadgeTargets().size());
        assertTrue(session.players().stream().allMatch(player -> player.alive()));
    }

    @Test void mergedNightQueuesOnlyOneCurrentRoundAcquiredAttack() {
        var session = session("snake_charmer", "imp", "ice_witch", "baron", "monk", "soldier", "chef");
        SessionTestAccess.beginLaterNight(session, 0);
        var witch = session.players().get(2);
        session.selectAbility(witch.id(), ability(witch, "ice_witch_defer").instanceId(), new AbilityTarget.NoTarget());
        selectSnakeNight(session);
        session.tick(1);
        assertEquals(MatchPhase.MORNING, session.phase());
        assertEquals(2, session.round());
        SessionTestAccess.beginInitialNight(session, 2);
        selectSnakeNight(session);
        for (int tick = 3; tick < 10 && !session.prompts().hasPending(); tick++) session.tick(tick);
        var prompt = session.prompts().pending().stream().findFirst().orElseThrow();
        session.answerPrompt(prompt.player(), prompt.promptId(), target(session, 6));
        assertTrue(session.players().get(6).alive());
        for (int tick = 10; tick < 25 && session.phase() == MatchPhase.NIGHT_RESOLUTION; tick++) session.tick(tick);
        assertNull(session.resolution().failure());
        assertTrue(session.players().get(5).alive());
        assertTrue(session.players().get(6).alive());
        assertEquals(1, session.ledger().lethalAttempts().stream()
            .filter(attempt -> attempt.actor().equals(session.players().getFirst().id())).count());
    }

    @Test void acquiringDevourerDoesNotReplayTheCompletedInformationModifierStage() {
        var session = session("snake_charmer", "devourer", "baron", "monk", "soldier", "chef");
        SessionTestAccess.beginLaterNight(session, 0);
        select(session, 0, "snake_charmer_choose", 1);
        select(session, 1, "devourer_devour", 4);
        select(session, 3, "monk_protect", 5);
        session.forceCloseNightSelection();
        session.tick(1);
        assertTrue(session.statuses().find(session.players().get(4), net.methanium.veiled.game.content.core.CoreStatuses.DEVOURED,
            session.players().get(1).id()).isPresent());
        session.tick(2);
        assertEquals("devourer", session.players().getFirst().role().definition().id());
        assertFalse(session.prompts().hasPending());
        assertNull(session.resolution().failure());
        assertTrue(session.players().stream().noneMatch(player -> session.statuses().find(player,
            net.methanium.veiled.game.content.core.CoreStatuses.DEVOURED, session.players().getFirst().id()).isPresent()));
    }
}
