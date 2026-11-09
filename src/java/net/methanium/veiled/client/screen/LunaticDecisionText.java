package net.methanium.veiled.client.screen;

import net.minecraft.network.chat.Component;
import net.methanium.veiled.network.view.*;

final class LunaticDecisionText {
    private LunaticDecisionText() {}

    static Component summary(PlayerGameView view, LunaticDecisionView choice) {
        var target = choice.target() == null
            ? Component.translatable("gui.veiled.lunatic_state." + choice.state().name().toLowerCase(java.util.Locale.ROOT))
            : target(view, choice.target());
        return Component.translatable("tooltip.veiled.lunatic_choice", KnowledgeTextFormatter.player(view, choice.sourcePlayer()),
            Component.translatable(choice.actionNameKey()), target, Component.translatable(choice.locked()
                ? "tooltip.veiled.lunatic_choice.locked" : "tooltip.veiled.lunatic_choice.selected"));
    }

    private static Component target(PlayerGameView view, AbilityTargetData target) {
        var players = Component.literal(String.join(", ", target.players().stream()
            .map(id -> KnowledgeTextFormatter.player(view, id).getString()).toList()));
        return switch (target.kind()) {
            case PLAYER -> players;
            case PLAYER_LIST -> target.players().isEmpty() ? Component.translatable("gui.veiled.lunatic_empty_choice") : players;
            case PLAYER_ROLE_GUESS -> Component.translatable("gui.veiled.lunatic_guess", players, Component.translatable("role.veiled." + target.roleId() + ".name"));
            case PLAYER_DIRECTION -> Component.translatable("gui.veiled.lunatic_direction", players,
                Component.translatable("gui.veiled.direction." + target.roleId().toLowerCase(java.util.Locale.ROOT)));
            case ROLE -> Component.translatable("role.veiled." + target.roleId() + ".name");
            case TEXT -> Component.literal(target.text());
            case GUESS_LIST -> Component.literal(String.join(", ", target.guesses().stream().map(guess ->
                Component.translatable("gui.veiled.lunatic_guess", KnowledgeTextFormatter.player(view, guess.player()),
                    Component.translatable("role.veiled." + guess.roleId() + ".name")).getString()).toList()));
            case NONE -> Component.translatable("gui.veiled.lunatic_no_target");
        };
    }
}
