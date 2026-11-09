package net.methanium.veiled.network;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.netty.buffer.Unpooled;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.game.ability.TargetSpec;
import net.methanium.veiled.game.meeting.MeetingState;
import net.methanium.veiled.network.view.*;

class PlayerGameViewCodecTest {
    @Test void privateLunaticChoicesKeepTypedTargetsAndConfirmationInBothCodecs() {
        var session = net.methanium.veiled.game.TestSessionFactory.createNightSelection(2);
        var viewer = session.players().getFirst().id();
        var source = session.players().get(1).id();
        var service = new PlayerViewService();
        var shared = service.buildPublic(session, 7);
        var base = service.buildPrivate(session, viewer, 8, shared);
        var targets = List.of(AbilityTargetData.player(viewer), AbilityTargetData.players(List.of()),
            AbilityTargetData.from(new net.methanium.veiled.game.ability.AbilityTarget.PlayerDirectionTarget(viewer,
                net.methanium.veiled.game.ability.SeatDirection.CLOCKWISE)),
            AbilityTargetData.from(new net.methanium.veiled.game.ability.AbilityTarget.PlayerRoleGuessTarget(viewer, "monk")));
        var decisions = new java.util.ArrayList<LunaticDecisionView>();
        for (var target : targets) decisions.add(new LunaticDecisionView(UUID.randomUUID(), source, 1, 3, "imp_kill", "name", "kill",
            net.methanium.veiled.game.action.NightDecisionState.SELECTED, false, target, target == targets.getFirst() ? List.of(viewer) : List.of()));
        decisions.add(new LunaticDecisionView(UUID.randomUUID(), source, 1, 4, "imp_kill", "name", "kill",
            net.methanium.veiled.game.action.NightDecisionState.PASSED, true, null, List.of()));
        var original = new PrivatePlayerView(base.matchId(), base.revision(), base.publicRevision(), base.sampledTick(), base.viewerId(),
            base.ownRole(), base.ownWinConditions(), base.alive(), base.nightReady(), base.deadYesVotesRemaining(), base.abilities(), base.prompts(),
            base.knowledge(), base.badTeamMembers(), base.requiredPosition(), base.nomination(), base.earlyEndVote(), base.vote(),
            base.privateHitmanTargetRoleIds(), base.privateHitmanCompletedRoleIds(), base.privateHunterTrophies(), base.privatePlaguePlayers(),
            base.privateHostessNeighbours(), base.privateAdderPoisonPlayers(), base.privateAdderKillPlayers(), decisions, List.of(source),
            new NightResponseView(true, 19, false));
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            PlayerGameViewCodec.PRIVATE_CODEC.encode(buffer, original);
            assertEquals(original, PlayerGameViewCodec.PRIVATE_CODEC.decode(buffer));
            assertEquals(0, buffer.readableBytes());
            buffer.clear();
            PlayerGameViewCodec.CODEC.encode(buffer, original.combine(shared));
            assertEquals(original.combine(shared), PlayerGameViewCodec.CODEC.decode(buffer));
            assertEquals(0, buffer.readableBytes());
            buffer.clear();
            PlayerGameViewCodec.PUBLIC_CODEC.encode(buffer, shared);
            assertEquals(shared, PlayerGameViewCodec.PUBLIC_CODEC.decode(buffer));
            assertEquals(0, buffer.readableBytes());
        } finally { buffer.release(); }
    }

    @Test
    void roundTripsMeetingActionsWithoutShiftingLaterFields() {
        UUID nominee = UUID.randomUUID();
        var partner = UUID.randomUUID();
        var subjects = List.of(net.methanium.veiled.game.information.InformationSubject.none(),
            net.methanium.veiled.game.information.InformationSubject.player(nominee),
            net.methanium.veiled.game.information.InformationSubject.players(List.of(nominee, partner)));
        var knowledge = subjects.stream().map(subject -> new KnowledgeView(
            net.methanium.veiled.game.information.ObservationType.COUNT_RESULT, subject,
            net.methanium.veiled.game.information.InformationValue.integer(1), "chambermaid_info", 4, MatchPhase.NIGHT_RESOLUTION)).toList();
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
                    List.of("monk", "soldier")), new PositionView(net.methanium.veiled.map.PositionKind.MEETING_SEAT,
                        "veiled:match", 1, 64, 2, 0.5, 80, true),
                new NominationView(true, 2, TargetSpec.publicPlayer(net.methanium.veiled.game.ability.TargetLifeRequirement.DEAD, true)
                    .withExclusions(List.of(new net.methanium.veiled.game.ability.TargetExclusion(nominee,
                        "tooltip.veiled.target.exorcist_previous"))), List.of(nominee)), earlyEnd,
                new TableLayoutView(8, 2), new MeetingPublicView(MeetingState.DISCUSSION, null, List.of(nominee), 852, 0),
                PrivateVoteView.inactive(), new ClientTimingView(60, 20),
                new GameResultView("GOOD", "test", "test", List.of(), List.of(
                    new net.methanium.veiled.game.presentation.PublicDeathAnnouncement("splash.veiled.public_death.single", "Alice")), List.of(
                    new net.methanium.veiled.game.presentation.PublicDeclaration(1, 3, "heretic", "", "role.veiled.monk"))),
                List.of(), List.of(), -1, List.of(
                    new net.methanium.veiled.game.presentation.PublicDeclaration(1, 3, "heretic", "", "role.veiled.monk")));
            RegistryFriendlyByteBuf buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
            try {
                PlayerGameViewCodec.CODEC.encode(buffer, original);
                assertEquals(original, PlayerGameViewCodec.CODEC.decode(buffer));
                assertEquals(0, buffer.readableBytes());
            } finally {
                buffer.release();
            }
        }
    }
}
