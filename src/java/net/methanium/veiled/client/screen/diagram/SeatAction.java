package net.methanium.veiled.client.screen.diagram;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.game.knowledge.presentation.ActionPresentationRegistry;
import net.methanium.veiled.game.mechanics.action.night.NightDecisionState;
import net.methanium.veiled.game.mechanics.meeting.MeetingState;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.network.view.gameplay.PlayerGameView;
import net.methanium.veiled.network.view.gameplay.participant.AbilityView;
import net.methanium.veiled.network.view.gameplay.publicview.MeetingPublicView;
import net.minecraft.resources.Identifier;

/** A badge with a background on the table in front of a seat. A number replaces the icon where the order matters. */
record SeatAction(Identifier icon, int number, Look look) {
    private static final Identifier NOMINATE = Veiled.id("textures/gui/sprites/ui/actions/nominate.png");

    enum Look {
        SAVED("saved"), SAVED_OPEN("saved_open"), DRAFT("draft"), DRAFT_OPEN("draft_open");

        final Identifier background;
        Look(String name) { background = Veiled.id("textures/gui/sprites/ui/action_badges/" + name + ".png"); }
    }

    /** Tonight's choice. It keeps its background until the night ends and is an ordinary badge afterwards. */
    static boolean tonight(PlayerGameView view, AbilityView ability) {
        return (view.phase() == MatchPhase.NIGHT_SELECTION || view.phase() == MatchPhase.NIGHT_RESOLUTION)
            && ability.nightDecisionState() == NightDecisionState.SELECTED;
    }

    static boolean nominated(MeetingPublicView meeting, UUID player) {
        return meeting != null && player.equals(meeting.currentNominee()) && (meeting.state() == MeetingState.NOMINATION_PENDING
            || meeting.state() == MeetingState.RETURNING_TO_SEATS || meeting.state() == MeetingState.VOTING);
    }

    static List<SeatAction> publicActions(MeetingPublicView meeting, UUID player) {
        return nominated(meeting, player) ? List.of(new SeatAction(NOMINATE, 0, Look.DRAFT)) : List.of();
    }

    static List<SeatAction> of(PlayerGameView view, UUID player, DiagramInteractionSnapshot interaction) {
        var actions = new ArrayList<>(publicActions(view.meeting(), player));
        boolean chosen = interaction.active() && interaction.selected(player), placed = false;
        var look = interaction.draft() ? Look.DRAFT_OPEN : Look.SAVED_OPEN;
        for (var prompt : view.prompts()) {
            if (prompt.promptId().equals(interaction.actionHandle())) {
                if (chosen) actions.add(action(prompt.abilityId(), prompt.presentationId(), interaction.orderedPlayers(), player, look));
                placed = true;
            } else if (prompt.ownerId().equals(view.selfId()) && (view.phase() == MatchPhase.NIGHT_SELECTION || view.phase() == MatchPhase.NIGHT_RESOLUTION)
                    && prompt.progress() != null && prompt.progress().acceptedTarget() != null) {
                var targets = prompt.progress().acceptedTarget().toDomain().explicitPlayers();
                if (targets.contains(player)) actions.add(action(prompt.abilityId(), prompt.presentationId(), targets, player, Look.SAVED));
            }
        }
        for (var ability : view.abilities()) {
            if (ability.instanceId().equals(interaction.actionHandle())) {
                if (chosen) actions.add(action(ability.id(), ability.presentationId(), interaction.orderedPlayers(), player, look));
                placed = true;
            } else if (tonight(view, ability) && ability.selectedTarget() != null) {
                var targets = ability.selectedTarget().toDomain().explicitPlayers();
                if (targets.contains(player)) actions.add(action(ability.id(), ability.presentationId(), targets, player, Look.SAVED));
            }
        }
        if (chosen && !placed) actions.add(interaction.nomination() ? new SeatAction(NOMINATE, 0, look)
            : action(interaction.abilityId(), interaction.presentationId(), interaction.orderedPlayers(), player, look));
        return actions;
    }

    private static SeatAction action(String ability, String presentation, List<UUID> targets, UUID player, Look look) {
        var badge = ability == null ? DiagramBadge.GENERIC : DiagramBadge.fromId(ActionPresentationRegistry.badgeIdForAbility(ability));
        return new SeatAction(badge.texture(), "cartographer".equals(presentation) ? targets.indexOf(player) + 1 : 0, look);
    }
}
