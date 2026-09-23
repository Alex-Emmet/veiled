package net.methanium.veiled.client;

import net.minecraft.network.chat.Component;
import net.methanium.veiled.network.view.KnowledgeView;
import net.methanium.veiled.network.view.PlayerGameView;

public final class KnowledgeText {
    private KnowledgeText() {}

    public static Component format(PlayerGameView view, KnowledgeView entry) {
        var value = entry.value();
        Component body = switch (value.type()) {
            case BOOLEAN -> Component.literal(Boolean.toString(value.booleanValue()));
            case INTEGER -> Component.literal(Integer.toString(value.integerValue()));
            case ROLE -> ClientText.role(value.roleId());
            case PLAYER -> Component.literal(ClientText.playerName(view, value.player()));
            case PLAYERS -> Component.literal(value.players().stream().map(id -> ClientText.playerName(view, id)).toList().toString());
            case ROLES -> Component.literal(value.roleIds().toString());
            case CANDIDATE_ROLE -> value.candidateRole().noneInPlay()
                ? Component.translatable("knowledge.veiled.candidate.none")
                : Component.translatable("knowledge.veiled.candidate",
                    ClientText.playerName(view, value.candidateRole().players().get(0)),
                    ClientText.playerName(view, value.candidateRole().players().get(1)),
                    ClientText.role(value.candidateRole().roleId()));
            case TEXT -> Component.literal(value.textValue());
            default -> Component.translatable("knowledge.veiled.unknown");
        };
        Component timing = entry.phase() == net.methanium.veiled.game.MatchPhase.STARTING
            ? Component.literal("Starting information")
            : Component.literal("Night " + (entry.round() + 1));
        return Component.translatable("knowledge.veiled.entry", timing, body);
    }
}
