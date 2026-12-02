package net.methanium.veiled.network;

import net.methanium.veiled.game.knowledge.information.delivery.*;
import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.session.state.*;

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



import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static net.methanium.veiled.game.fixtures.ExpandedRoleTestSupport.*;

import net.methanium.veiled.game.mechanics.resolution.ExactWork;
import net.methanium.veiled.game.session.state.SessionTestAccess;
import net.methanium.veiled.network.payload.match.PublicMatchViewPayload;
import net.methanium.veiled.network.payload.match.PrivatePlayerViewPayload;
import net.methanium.veiled.network.payload.match.ObserverMatchViewPayload;
import net.methanium.veiled.network.projection.gameplay.MatchSnapshots;
import net.minecraft.network.codec.StreamCodec;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.netty.buffer.Unpooled;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;
import net.methanium.veiled.game.mechanics.meeting.MeetingState;
import net.methanium.veiled.network.view.gameplay.*;
import net.methanium.veiled.network.view.gameplay.publicview.*;
import net.methanium.veiled.network.view.gameplay.participant.*;
import net.methanium.veiled.network.view.setup.settings.*;
import net.methanium.veiled.network.view.setup.roster.*;
import net.methanium.veiled.network.view.setup.room.*;
import net.methanium.veiled.network.view.cartography.*;
import net.methanium.veiled.network.view.reference.*;
import net.methanium.veiled.network.view.recap.*;

class PlayerGameViewCodecTest {
    @Test void privateLunaticChoicesKeepTypedTargetsAndConfirmation() {
        var session = net.methanium.veiled.game.fixtures.TestSessionFactory.createNightSelection(2);
        var viewer = session.players().getFirst().id();
        var source = session.players().get(1).id();
        var service = new PlayerViewService();
        var shared = service.buildPublic(session, 7);
        var base = service.buildPrivate(session, viewer, 8, shared);
        var targets = List.of(AbilityTargetData.player(viewer), AbilityTargetData.players(List.of()),
            AbilityTargetData.from(new net.methanium.veiled.game.mechanics.ability.target.AbilityTarget.PlayerDirectionTarget(viewer,
                net.methanium.veiled.game.mechanics.ability.target.SeatDirection.CLOCKWISE)),
            AbilityTargetData.from(new net.methanium.veiled.game.mechanics.ability.target.AbilityTarget.PlayerRoleGuessTarget(viewer, "monk")));
        var decisions = new java.util.ArrayList<LunaticDecisionView>();
        for (var target : targets) decisions.add(new LunaticDecisionView(UUID.randomUUID(), source, 1, 3, "imp_kill", "name", "kill",
            net.methanium.veiled.game.mechanics.action.night.NightDecisionState.SELECTED, false, target, target == targets.getFirst() ? List.of(viewer) : List.of()));
        decisions.add(new LunaticDecisionView(UUID.randomUUID(), source, 1, 4, "imp_kill", "name", "kill",
            net.methanium.veiled.game.mechanics.action.night.NightDecisionState.PASSED, true, null, List.of()));
        var original = new PrivatePlayerView(
            base.matchId(),
            base.revision(),
            base.publicRevision(),
            base.sampledTick(),
            base.viewerId(),
            base.ownRole(),
            base.ownWinConditions(),
            base.alive(),
            base.nightReady(),
            base.deadYesVotesRemaining(),
            base.abilities(),
            base.prompts(),
            base.knowledge(),
            base.badTeamMembers(),
            base.requiredPosition(),
            base.nomination(),
            base.earlyEndVote(),
            base.vote(),
            new net.methanium.veiled.network.view.gameplay.participant.RolePrivateState(base.roleState().hitmanTargets(), base.roleState().hitmanCompleted(), base.roleState().hunterTrophies(), base.roleState().plaguePlayers(), base.roleState().hostessNeighbours(), base.roleState().adderPoisonPlayers(), base.roleState().adderKillPlayers(), decisions, List.of(source)));
        assertProductionRoundTrip(shared, original);
    }

    @Test void productionPayloadsRoundTripAndAssembleAtMatchingRevisions() {
        var session = net.methanium.veiled.game.fixtures.TestSessionFactory.createConfiguredRoles("monk", "imp", "saint");
        net.methanium.veiled.game.session.state.SessionTestAccess.beginLaterNight(session, 0);
        var service = new PlayerViewService();
        var shared = service.buildPublic(session, 7);
        assertProductionRoundTrip(shared, service.buildPrivate(session, session.players().getFirst().id(), 8, shared));
    }

    @Test void deferredChoiceProgressRoundTripsOnOwnerPayloadOnly() {
        var session = net.methanium.veiled.game.fixtures.ExpandedRoleTestSupport.session(
            "moonchild", "imp", "monk", "chef", "soldier");
        var owner = session.players().getFirst().id();
        var target = session.players().get(2).id();
        net.methanium.veiled.game.session.state.SessionTestAccess.beginFreeDay(session, 0);
        session.executePlayer(owner);
        var choice = session.choices().pending().getFirst();
        var service = new PlayerViewService();
        var before = service.buildPublic(session, 7);
        var awaiting = service.buildPrivate(session, owner, 8, before);
        assertEquals(ChoiceViewState.AWAITING_INPUT, awaiting.prompts().getFirst().progress().state());
        assertProductionRoundTrip(before, awaiting);

        session.answerPrompt(owner, choice.id(),
            new net.methanium.veiled.game.mechanics.ability.target.AbilityTarget.PlayerTarget(target));
        var after = service.buildPublic(session, 9);
        var accepted = service.buildPrivate(session, owner, 10, after);
        var prompt = accepted.prompts().getFirst();
        assertEquals(false, prompt.canAnswer());
        assertEquals(awaiting.prompts().getFirst().promptId(), prompt.promptId());
        assertEquals(new ChoiceProgressView(ChoiceViewState.ACCEPTED, AbilityTargetData.player(target),
            "gui.veiled.choice.before_night_actions"), prompt.progress());
        assertEquals(List.of(), service.buildPrivate(session, target, 11, after).prompts());
        assertProductionRoundTrip(after, accepted);
    }

    @Test void lateNightChoicesRoundTripPrivatelyWithoutDeadlines() {
        var session = session("moonchild", "ravenkeeper", "shabaloth", "klutz", "chef", "soldier", "slayer");
        SessionTestAccess.beginLaterNight(session, 0);
        var moonchild = session.players().getFirst().id();
        var ravenkeeper = session.players().get(1).id();
        var attacker = session.players().get(2);
        session.selectAbility(attacker.id(), ability(attacker, "shabaloth_kill").instanceId(), pair(session, 0, 1));
        session.forceCloseNightSelection();
        for (int i = 0; i < 10 && !session.prompts().hasPending(); i++) session.tick(session.currentTick() + 1);

        var views = new PlayerViewService();
        var shared = views.buildPublic(session, 1);
        var own = views.buildPrivate(session, moonchild, 2, shared);
        assertTrue(own.prompts().getFirst().canAnswer());
        assertNull(own.prompts().getFirst().progress().inputDeadline());
        assertProductionRoundTrip(shared, own);

        var ordinary = views.buildPrivate(session, ravenkeeper, 3, shared);
        assertTrue(ordinary.prompts().getFirst().canAnswer());
        assertNull(ordinary.prompts().getFirst().progress());
        assertProductionRoundTrip(shared, ordinary);
        var bystander = views.buildPrivate(session, attacker.id(), 4, shared);
        assertTrue(bystander.prompts().isEmpty());
        assertProductionRoundTrip(shared, bystander);

        session.resolution().enqueueChoiceEvaluation(ExactWork.completed(List.of()), () -> {});
        var sharedDuringEvaluation = views.buildPublic(session, 5);
        var suspended = views.buildPrivate(session, moonchild, 6, sharedDuringEvaluation);
        assertNull(suspended.prompts().getFirst().progress().inputDeadline());
        assertFalse(suspended.prompts().getFirst().canAnswer());
        assertFalse(views.buildPrivate(session, ravenkeeper, 7, sharedDuringEvaluation).prompts().getFirst().canAnswer());
        assertProductionRoundTrip(sharedDuringEvaluation, suspended);
    }

    @Test void hostessMarkersWaitForPublicDeathReveal() {
        var session = session("hostess", "ravenkeeper", "chef", "imp", "soldier");
        var hostess = session.players().getFirst();
        var neighbor = session.seats().nextAlive(hostess);
        var views = new PlayerViewService();
        var before = views.build(session, hostess.id()).roleState().hostessNeighbours();

        neighbor.markDead();
        assertTrue(session.presentation().publiclyAlive(neighbor.id()));
        assertNotEquals(neighbor.id(), session.seats().nextAlive(hostess).id());
        assertEquals(before, views.build(session, hostess.id()).roleState().hostessNeighbours());

        session.presentation().revealLifeState(neighbor.id());
        assertFalse(views.build(session, hostess.id()).roleState().hostessNeighbours().contains(neighbor.id()));
    }

    private static void assertProductionRoundTrip(PublicMatchView shared, PrivatePlayerView own) {
        var publicPacket = roundTrip(PublicMatchViewPayload.CODEC, new PublicMatchViewPayload(shared));
        var privatePacket = roundTrip(PrivatePlayerViewPayload.CODEC, new PrivatePlayerViewPayload(own));
        var observerPacket = roundTrip(ObserverMatchViewPayload.CODEC, new ObserverMatchViewPayload(shared));
        assertEquals(shared, publicPacket.view());
        assertEquals(own, privatePacket.view());
        assertEquals(publicPacket.view(), observerPacket.view());
        var snapshots = new MatchSnapshots();
        assertNull(snapshots.receive(privatePacket.view(), own.viewerId()));
        assertEquals(own.combine(shared), snapshots.receive(publicPacket.view()));
    }

    private static <T> T roundTrip(StreamCodec<RegistryFriendlyByteBuf, T> codec, T value) {
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            codec.encode(buffer, value);
            var decoded = codec.decode(buffer);
            assertEquals(0, buffer.readableBytes());
            return decoded;
        } finally {
            io.netty.util.ReferenceCountUtil.release(buffer);
        }
    }

    @Test
    void roundTripsMeetingActionsWithoutShiftingLaterFields() {
        UUID nominee = UUID.randomUUID();
        var partner = UUID.randomUUID();
        var subjects = List.of(net.methanium.veiled.game.knowledge.information.value.InformationSubject.none(),
            net.methanium.veiled.game.knowledge.information.value.InformationSubject.player(nominee),
            net.methanium.veiled.game.knowledge.information.value.InformationSubject.players(List.of(nominee, partner)));
        var knowledge = subjects.stream().map(subject -> new KnowledgeView(
            net.methanium.veiled.game.knowledge.information.delivery.ObservationType.COUNT_RESULT, subject,
            net.methanium.veiled.game.knowledge.information.value.InformationValue.integer(1), "chambermaid_info", 4, MatchPhase.NIGHT_RESOLUTION)).toList();
        for (EarlyEndVoteView earlyEnd : List.of(new EarlyEndVoteView(true, false, 73),
                new EarlyEndVoteView(false, true, 0), EarlyEndVoteView.inactive())) {
            PlayerGameView original = new PlayerGameView(UUID.randomUUID(), UUID.randomUUID(), MatchPhase.MEETING,
                4, 852, new RolePublicView("test", "test", "test", "test", "test", "GOOD", "VILLAGER", 0, 0, 0),
                List.of(), true, false, 2, List.of(), List.of(), knowledge, List.of(), List.of(), List.of(),
                new RosterConfigurationView(5, 1, 1, 1), new PublicMatchParametersView(List.of(
                    new PublicRoleRuleView("hitman", "hitman_contract", List.of(
                        PublicRuleArgumentView.number("count", 3),
                        PublicRuleArgumentView.translation("visibility", "letter.veiled.roster.visibility.public"))),
                    new PublicRoleRuleView("hitman", "hitman_progress", List.of(
                        PublicRuleArgumentView.translation("mode", "letter.veiled.roster.setting.enabled")))),
                    List.of("monk", "soldier")), new PositionView(net.methanium.veiled.map.model.position.PositionKind.MEETING_SEAT,
                        "veiled:match", 1, 64, 2, 0.5, 80, true),
                new NominationView(true, 2, TargetSpec.publicPlayer(net.methanium.veiled.game.mechanics.ability.target.TargetLifeRequirement.DEAD, true)
                    .withExclusions(List.of(new net.methanium.veiled.game.mechanics.ability.target.TargetExclusion(nominee,
                        "tooltip.veiled.target.exorcist_previous"))), List.of(nominee)), earlyEnd,
                new TableLayoutView(8, 2), new MeetingPublicView(MeetingState.DISCUSSION, null, List.of(nominee), 852, 0),
                PrivateVoteView.inactive(), new ClientTimingView(60, 20),
                new GameResultView("GOOD", "test", "test", List.of(), List.of(
                    new net.methanium.veiled.game.knowledge.presentation.PublicDeathAnnouncement(3, 2, List.of(nominee, partner), "splash.veiled.public_death.single", "Alice")), List.of(
                    new net.methanium.veiled.game.knowledge.presentation.PublicDeclaration(1, 3, "heretic", "", "role.veiled.monk"))),
                List.of(), List.of(), -1, List.of(
                    new net.methanium.veiled.game.knowledge.presentation.PublicDeclaration(1, 3, "heretic", "", "role.veiled.monk")));
            var shared = new PublicMatchView(original.matchId(), 7, 0, original.phase(), original.round(),
                original.ticksRemaining(), original.players(), original.publicActions(), original.publicRoster(),
                original.publicParameters(), original.tableLayout(), original.meeting(), original.clientTiming(),
                original.result(), original.publicDeclarations(), original.paused());
            var own = new PrivatePlayerView(original.matchId(), 8, shared.revision(), 0, original.selfId(),
                original.ownRole(), original.ownWinConditions(), original.alive(), original.nightReady(),
                original.deadYesVotesRemaining(), original.abilities(), original.prompts(), original.knowledge(),
                original.badTeamMembers(), original.requiredPosition(), original.nomination(), original.earlyEndVote(),
                original.vote(), original.roleState());
            assertEquals(original, own.combine(shared));
            assertProductionRoundTrip(shared, own);
        }
    }
}
