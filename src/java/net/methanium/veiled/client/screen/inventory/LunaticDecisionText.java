package net.methanium.veiled.client.screen.inventory;

import net.methanium.veiled.client.screen.*;
import net.methanium.veiled.client.screen.book.reference.KnowledgeTextFormatter;

import net.minecraft.network.chat.Component;
import net.methanium.veiled.network.view.gameplay.*;
import net.methanium.veiled.network.view.gameplay.publicview.*;
import net.methanium.veiled.network.view.gameplay.participant.*;
import net.methanium.veiled.network.view.setup.settings.*;
import net.methanium.veiled.network.view.setup.roster.*;
import net.methanium.veiled.network.view.setup.room.*;
import net.methanium.veiled.network.view.cartography.*;
import net.methanium.veiled.network.view.reference.*;
import net.methanium.veiled.network.view.recap.*;

final class LunaticDecisionText {
    private LunaticDecisionText() {}

    static Component summary(PlayerGameView view, LunaticDecisionView choice) {
        return Component.translatable("tooltip.veiled.lunatic_choice", KnowledgeTextFormatter.player(view, choice.sourcePlayer()),
            Component.translatable(choice.actionNameKey()), target(view, choice), Component.translatable(choice.locked()
                ? "tooltip.veiled.lunatic_choice.locked" : "tooltip.veiled.lunatic_choice.selected"));
    }

    static Component target(PlayerGameView view, LunaticDecisionView choice) {
        return choice.target() == null
            ? Component.translatable("gui.veiled.lunatic_state." + choice.state().name().toLowerCase(java.util.Locale.ROOT))
            : target(view, choice.target());
    }

    static Component target(PlayerGameView view, AbilityTargetData target) {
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
