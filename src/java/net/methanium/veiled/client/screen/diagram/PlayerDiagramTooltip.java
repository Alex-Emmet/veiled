package net.methanium.veiled.client.screen.diagram;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.client.setup.*;
import net.methanium.veiled.client.screen.book.reference.KnowledgeTextFormatter;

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
            .<Component>map(action -> Component.translatable("tooltip.veiled.your_action", Component.translatable(action.name())))
            .toList());
        var history = net.methanium.veiled.client.history.ClientMatchHistory.status(view.matchId());
        if (history != net.methanium.veiled.client.history.ClientMatchHistory.Status.CURRENT) {
            ownActions.add(Component.translatable(history == net.methanium.veiled.client.history.ClientMatchHistory.Status.LOADING
                ? "tooltip.veiled.history.loading" : "tooltip.veiled.history.unavailable"));
        }
        for (var action : view.publicActions()) {
            if (!action.target().players().contains(player.player().id())) continue;
            String key = net.methanium.veiled.game.knowledge.presentation.ActionPresentationRegistry.byId(action.presentationId()).publicSentenceKey();
            if (key.isBlank()) continue;
            ownActions.add(Component.translatable(key, KnowledgeTextFormatter.player(view, player.player().id())));
        }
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
        for (KnowledgeView entry : view.knowledge()) {
            if (!referencesPlayer(entry, player.player().id())) continue;
            List<Component> entryLines = entry.value().type() == InformationValueType.GRIMOIRE
                ? grimoireLines(view, entry, player.player().id())
                : List.of(KnowledgeTextFormatter.format(view, entry));
            if (!entryLines.isEmpty()) knowledge.add(new PlayerTooltipSection(KnowledgeTextFormatter.timing(entry), entryLines));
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

    private static List<Component> grimoireLines(PlayerGameView view, KnowledgeView knowledge, UUID playerId) {
        return knowledge.value().grimoire().stream().filter(entry -> entry.player().equals(playerId)).findFirst()
            .map(entry -> {
                List<Component> lines = new ArrayList<>();
                lines.add(roleName(view, entry.roleId()));
                for (var mark : entry.marks()) {
                    lines.add(switch (mark.type()) {
                        case STATUS -> Component.translatable("status.veiled." + mark.detailId());
                        case PROTECTED -> Component.translatable("knowledge.veiled.grimoire.protected");
                        case MURDER_TARGET -> Component.translatable("knowledge.veiled.grimoire.murder_target");
                        case BADGE -> Component.literal(mark.detailId().replace('_', ' '));
                    });
                }
                return List.copyOf(lines);
            }).orElseGet(List::of);
    }

    private static Component roleName(PlayerGameView view, String roleId) {
        return net.methanium.veiled.client.setup.ClientBookReferenceState.role(roleId)
            .<Component>map(role -> Component.translatable(role.name()))
            .orElseGet(() -> Component.translatable("role.veiled." + roleId + ".name"));
    }

    private static boolean referencesPlayer(KnowledgeView entry, UUID playerId) {
        if (entry.subject().players().contains(playerId)) return true;
        var value = entry.value();
        return switch (value.type()) {
            case PLAYER -> playerId.equals(value.player());
            case PLAYERS -> value.players().contains(playerId);
            case PLAYER_ROLE_PAIRS -> value.playerRoles().stream().anyMatch(pair -> pair.player().equals(playerId));
            case CANDIDATE_ROLE -> !value.candidateRole().noMatchingRegistration() && value.candidateRole().players().contains(playerId);
            case GRIMOIRE -> value.grimoire().stream().anyMatch(mark -> mark.player().equals(playerId));
            default -> false;
        };
    }
}
