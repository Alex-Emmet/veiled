package net.methanium.veiled.client.screen;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import net.minecraft.network.chat.Component;
import net.methanium.veiled.game.information.InformationValueType;
import net.methanium.veiled.network.view.KnowledgeView;
import net.methanium.veiled.network.view.PlayerGameView;

final class PlayerDiagramTooltip {
    private PlayerDiagramTooltip() {}

    static List<Component> lines(PlayerGameView view, DiagramPlayer player) {
        List<Component> lines = new ArrayList<>();
        lines.add(Component.literal(player.player().name()));
        lines.add(Component.translatable(player.player().alive() ? "status.veiled.alive" : "status.veiled.dead"));
        for (var action : player.ownActions()) lines.add(Component.translatable("tooltip.veiled.your_action", Component.translatable(action.name())));
        for (KnowledgeView entry : view.knowledge()) {
            if (!referencesPlayer(entry, player.player().id())) continue;
            if (entry.value().type() == InformationValueType.GRIMOIRE) {
                entry.value().grimoire().stream().filter(marked -> marked.player().equals(player.player().id())).findFirst().ifPresent(marked -> {
                    Component role = view.possibleRoles().stream().filter(value -> value.id().equals(marked.roleId()))
                        .<Component>map(value -> Component.translatable(value.name()))
                        .findFirst().orElseGet(() -> Component.translatable("role.veiled." + marked.roleId() + ".name"));
                    lines.add(role);
                    for (var mark : marked.marks()) lines.add(switch (mark.type()) {
                        case STATUS -> Component.translatable("status.veiled." + mark.detailId());
                        case PROTECTED -> Component.translatable("knowledge.veiled.grimoire.protected");
                        case MURDER_TARGET -> Component.translatable("knowledge.veiled.grimoire.murder_target");
                    });
                });
            } else {
                lines.add(KnowledgeTextFormatter.formatTimed(view, entry));
            }
        }
        return List.copyOf(lines);
    }

    private static boolean referencesPlayer(KnowledgeView entry, UUID playerId) {
        if (playerId.equals(entry.targetPlayer())) return true;
        var value = entry.value();
        return switch (value.type()) {
            case PLAYER -> playerId.equals(value.player());
            case PLAYERS -> value.players().contains(playerId);
            case PLAYER_ROLE_PAIRS -> value.playerRoles().stream().anyMatch(pair -> pair.player().equals(playerId));
            case CANDIDATE_ROLE -> !value.candidateRole().noneInPlay() && value.candidateRole().players().contains(playerId);
            case GRIMOIRE -> value.grimoire().stream().anyMatch(mark -> mark.player().equals(playerId));
            default -> false;
        };
    }
}
