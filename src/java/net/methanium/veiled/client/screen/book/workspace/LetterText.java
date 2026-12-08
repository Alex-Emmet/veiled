package net.methanium.veiled.client.screen.book.workspace;

import net.methanium.veiled.client.presentation.*;

import net.methanium.veiled.client.screen.*;
import net.methanium.veiled.client.screen.book.reference.RoleBookTermStyle;
import net.methanium.veiled.client.screen.letters.model.LetterAction;
import net.methanium.veiled.client.screen.letters.model.LetterSpan;

import java.util.Locale;
import java.util.UUID;
import net.methanium.veiled.presentation.text.GameTerm;

import net.methanium.veiled.client.presentation.VeiledRoleText;
import net.methanium.veiled.network.view.reference.BookReferenceView;
import net.methanium.veiled.network.view.gameplay.PlayerGameView;
import net.methanium.veiled.network.view.gameplay.publicview.RolePublicView;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;

final class LetterText {
    private LetterText() {}

    static LetterSpan role(BookReferenceView reference, String roleId) {
        var role = reference.roles().stream().filter(candidate -> candidate.id().equals(roleId)).findFirst()
            .orElseThrow(() -> new IllegalArgumentException("Unknown letter role: " + roleId));
        return role(role);
    }

    static LetterSpan role(RolePublicView role) {
        Component tooltip = Component.empty().append(VeiledRoleText.archetype(role))
            .append(Component.literal(" · ").withStyle(ChatFormatting.DARK_GRAY)).append(VeiledRoleText.team(role))
            .append("\n").append(Component.translatable("tooltip.veiled.role.open_book").withStyle(ChatFormatting.GRAY));
        return new LetterSpan(VeiledRoleText.roleName(role).withStyle(style -> style
            .withUnderlined(true)
            .withHoverEvent(new HoverEvent.ShowText(tooltip))), new LetterAction.OpenRole(role.id()));
    }

    static LetterSpan player(PlayerGameView game, UUID id) {
        if (id == null) throw new IllegalArgumentException("Letter information requires a target player");
        return LetterSpan.text(Component.literal(game.players().stream().filter(player -> player.id().equals(id))
            .map(player -> player.name()).findFirst().orElse(id.toString())));
    }

    static LetterSpan archetype(String archetype) {
        String id = archetype.toLowerCase(Locale.ROOT);
        return LetterSpan.text(RoleBookTermStyle.style(GameTerm.require(id), Component.translatable("archetype.veiled." + id)));
    }

    static LetterSpan number(int value) { return LetterSpan.text(Component.literal(Integer.toString(value))); }
    static LetterSpan raw(String value) { return LetterSpan.text(Component.literal(value)); }
    static LetterSpan translated(String key) { return LetterSpan.text(Component.translatable(key)); }

    static LetterSpan rosterCount(String archetype, int count) {
        return LetterSpan.text(RoleBookTermStyle.style(GameTerm.require(archetype), Component.translatable(
            "letter.veiled.roster.count." + archetype + (count == 1 ? ".singular" : ".plural"), count)));
    }
}
