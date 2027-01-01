package net.methanium.veiled.client.screen.diagram;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.client.setup.*;
import net.methanium.veiled.client.screen.book.reference.KnowledgeTextFormatter;
import net.methanium.veiled.client.presentation.ClientText;
import net.methanium.veiled.game.knowledge.information.grimoire.GrimoireEntry;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import net.minecraft.network.chat.Component;
import net.methanium.veiled.game.knowledge.information.value.InformationValueType;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.network.view.gameplay.participant.KnowledgeView;
import net.methanium.veiled.network.view.gameplay.PlayerGameView;

final class PlayerDiagramTooltip {
    private PlayerDiagramTooltip() {}

    static List<Component> lines(PlayerGameView view, DiagramPlayer player) {
        return model(view, player).flatten();
    }

    static PlayerTooltipModel model(PlayerGameView view, DiagramPlayer player) {
        List<Component> ownActions = new ArrayList<>(player.ownActions().stream()
            .filter(action -> !net.methanium.veiled.client.session.ClientNightInput.over(view, action))
            .<Component>map(action -> Component.translatable("tooltip.veiled.your_action", Component.translatable(action.name())))
            .toList());
        List<PlayerTooltipSection> knowledge = new ArrayList<>();
        for (var belief : LunaticDiagramProjection.instigatorBeliefsForTarget(view, player.player().id())) {
            ownActions.add(Component.translatable("tooltip.veiled.lunatic_instigator",
                KnowledgeTextFormatter.player(view, belief.subject().players().getFirst())));
        }
        if (view.roleState().plaguePlayers().contains(player.player().id())) {
            ownActions.add(Component.translatable("status.veiled.plague_infected"));
        }
        if (view.roleState().hostessNeighbours().contains(player.player().id())) {
            ownActions.add(Component.translatable("ability.veiled.hostess_protection.name"));
        }
        // Only what is true now. Players have to remember earlier events themselves.
        for (KnowledgeView entry : view.knowledge()) {
            if (!currentGrimoire(view, entry)) continue;
            entry.value().grimoire().stream().filter(detail -> detail.player().equals(player.player().id())).findFirst()
                .ifPresent(detail -> knowledge.add(new PlayerTooltipSection(KnowledgeTextFormatter.timing(entry), grimoireLines(detail))));
        }
        var observed = LunaticDiagramProjection.choicesForTarget(view, player.player().id());
        if (!observed.isEmpty()) knowledge.add(new PlayerTooltipSection(Component.translatable("tooltip.veiled.lunatic_choices"),
            observed.stream().<Component>map(choice -> Component.translatable("tooltip.veiled.lunatic_choice",
                KnowledgeTextFormatter.player(view, choice.sourcePlayer()), Component.translatable(choice.actionNameKey()),
                KnowledgeTextFormatter.player(view, player.player().id()), Component.translatable(choice.locked()
                    ? "tooltip.veiled.lunatic_choice.locked" : "tooltip.veiled.lunatic_choice.selected"))).toList()));
        return new PlayerTooltipModel(
            Component.literal(player.player().name()),
            Component.translatable(player.player().alive() ? "status.veiled.alive" : "status.veiled.dead"),
            badTeamRelationship(view, player.player().id()),
            ownActions,
            knowledge
        );
    }

    /** A Grimoire seen at night counts until the next night. The round already advances in the morning. */
    static boolean currentGrimoire(PlayerGameView view, KnowledgeView entry) {
        if (entry.value().type() != InformationValueType.GRIMOIRE) return false;
        return switch (view.phase()) {
            case NIGHT_SELECTION, NIGHT_RESOLUTION -> entry.round() == view.round();
            case STARTING, MORNING, FREE_DAY, MEETING, RETURN_HOME, GAME_END -> entry.round() >= view.round() - 1;
        };
    }

    private static Component badTeamRelationship(PlayerGameView view, UUID playerId) {
        if (playerId.equals(view.selfId())) return null;
        if (view.roleState().knownLunaticPlayers().contains(playerId)) return Component.translatable("tooltip.veiled.known_lunatic");

        RoleArchetype archetype = view.badTeamMembers().stream()
            .filter(member -> member.playerId().equals(playerId))
            .map(member -> member.archetype())
            .findFirst()
            .orElse(null);

        if (archetype == null) return null;
        return switch (archetype) {
            case INSTIGATOR -> Component.translatable("tooltip.veiled.bad_team.instigator");
            case ACCOMPLICE -> Component.translatable("tooltip.veiled.bad_team.accomplice");
            case VILLAGER, BURDENER, NEUTRAL -> null;
        };
    }

    static List<Component> grimoireLines(GrimoireEntry entry) {
        List<Component> lines = new ArrayList<>();
        lines.add(ClientBookReferenceState.role(entry.roleId())
            .<Component>map(role -> Component.translatable(role.name()))
            .orElseGet(() -> ClientText.role(entry.roleId())));
        for (var mark : entry.marks()) {
            lines.add(switch (mark.type()) {
                case STATUS -> Component.translatable("status.veiled." + mark.detailId());
                case PROTECTED -> Component.translatable("knowledge.veiled.grimoire.protected");
                case MURDER_TARGET -> Component.translatable("knowledge.veiled.grimoire.murder_target");
                case BADGE -> Component.literal(mark.detailId().replace('_', ' '));
            });
        }
        return List.copyOf(lines);
    }
}
