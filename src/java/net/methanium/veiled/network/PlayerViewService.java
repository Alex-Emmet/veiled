package net.methanium.veiled.network;

import java.util.List;
import java.util.UUID;

import net.methanium.veiled.config.ArchetypePreset;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.ability.AbilityInstance;
import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.game.ability.TargetSpec;
import net.methanium.veiled.game.ability.TargetSpecContext;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.game.meeting.MeetingState;
import net.methanium.veiled.game.role.RoleDefinition;
import net.methanium.veiled.game.role.RoleRegistry;
import net.methanium.veiled.network.view.AbilityView;
import net.methanium.veiled.network.view.AbilityTargetData;
import net.methanium.veiled.network.view.ArchetypePresetView;
import net.methanium.veiled.network.view.KnowledgeView;
import net.methanium.veiled.network.view.MeetingPublicView;
import net.methanium.veiled.network.view.PlayerGameView;
import net.methanium.veiled.network.view.PlayerPublicView;
import net.methanium.veiled.network.view.PrivateVoteView;
import net.methanium.veiled.network.view.PositionView;
import net.methanium.veiled.network.view.RolePublicView;

public final class PlayerViewService {
    public PlayerGameView build(GameSession session, UUID viewerId) {
        GamePlayer viewer = session.player(viewerId);
        List<PlayerPublicView> players = session.players().stream()
            .map(player -> new PlayerPublicView(
                player.id(), session.playerName(player.id()), player.alive(),
                player.voting().handState(), player.seatIndex()
            )).toList();

        RoleDefinition role = viewer.role().apparentDefinition();
        boolean voting = session.meeting().state() == MeetingState.VOTING;
        UUID currentVoter = session.meeting().currentVoter();
        boolean yourVoteTurn = voting && viewerId.equals(currentVoter);
        long publicTicksRemaining = voting ? 0 : session.phaseTicksRemaining();
        return new PlayerGameView(
            viewer.id(),
            session.phase(), session.round(), publicTicksRemaining,
            role.id(), role.nameTranslationKey(), role.team().name(), role.archetype().name(),
            viewer.alive(), viewer.nightReady(), viewer.voting().deadYesVotesRemaining(),
            viewer.abilities().stream().map(ability -> ability(session, viewer, ability)).toList(),
            viewer.knowledge().entries().stream().map(entry -> new KnowledgeView(
                entry.type(), entry.targetPlayer(), entry.value()
            )).toList(),
            players,
            preset(session.publicPreset(), session.players().size()),
            session.publicPreset().possibleRoleIds().stream()
                .map(RoleRegistry::get)
                .map(value -> new RolePublicView(value.id(), value.nameTranslationKey(),
                    value.team().name(), value.archetype().name()))
                .toList(),
            position(session, viewerId),
            new MeetingPublicView(
                session.meeting().state(),
                session.meeting().currentNominee(),
                session.meeting().boardOccupants(),
                session.meeting().discussionRemainingTicks(),
                session.meeting().nominationEndTick()
            ),
            yourVoteTurn
                ? new PrivateVoteView(
                    true,
                    session.meeting().remainingTicks(session.currentTick())
                )
                : PrivateVoteView.inactive()
        );
    }

    private AbilityView ability(GameSession session, GamePlayer viewer, AbilityInstance ability) {
        TargetSpec targetSpec = ability.definition().effectiveTargetSpec(
            new TargetSpecContext(session, viewer, ability));
        AbilityTarget selected = session.actions().selectedTarget(viewer.id(), ability.instanceId());
        return new AbilityView(
            ability.instanceId(), ability.definition().id(),
            ability.definition().nameTranslationKey(),
            ability.definition().descriptionTranslationKey(),
            ability.usesRemaining(), targetSpec,
            selected == null ? null : AbilityTargetData.from(selected),
            session.actions().selectionLocked(viewer.id())
        );
    }

    private ArchetypePresetView preset(ArchetypePreset preset, int playerCount) {
        var counts = preset.countsFor(playerCount);
        return new ArchetypePresetView(
            preset.id(), preset.minimumPlayers(), preset.maximumPlayers(),
            counts.villagers(), counts.burdeners(), counts.accomplices(), counts.instigators()
        );
    }

    private PositionView position(GameSession session, UUID playerId) {
        var assignment = session.positionFor(playerId);
        if (assignment == null) return null;
        var region = assignment.region();
        return new PositionView(
            assignment.kind(), region.levelId(), region.x(), region.y(), region.z(),
            region.radius(), 0
        );
    }
}
