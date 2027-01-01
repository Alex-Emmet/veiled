package net.methanium.veiled.client.screen.book.reference;

import net.methanium.veiled.client.presentation.*;
import net.methanium.veiled.client.setup.*;

import net.methanium.veiled.presentation.text.GameTerm;
import net.methanium.veiled.presentation.text.VeiledMarkup;

import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.Font;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;

public final class RoleBookText {
    public sealed interface Target {
        record Term(String id) implements Target {}
        record Role(String id) implements Target {}
    }
    private RoleBookText() {}

    public static Component translated(String key) {
        return parse(Component.translatable(key).getString());
    }

    /** The first two sentences, for tooltips that must not hide the screen behind them. */
    public static Component summary(String key) {
        String full = Component.translatable(key).getString();
        var sentences = full.split("(?<=[.!?])\\s+(?=[\\p{Lu}\\[])", 3);
        if (sentences.length < 3) return parse(full);
        return parse(sentences[0] + " " + sentences[1]).copy().append("\n")
            .append(Component.translatable("gui.veiled.table.more_in_book").withStyle(ChatFormatting.GRAY));
    }

    public static String termAt(Font font, Component text, int width, double x, double y) {
        var target = targetAt(font, text, width, x, y);
        return target instanceof Target.Term term ? term.id() : null;
    }

    public static Target targetAt(Font font, Component text, int width, double x, double y) {
        if (x < 0 || x >= width || y < 0) return null;
        var lines = font.split(text, Math.max(1, width));
        int line = (int) y / font.lineHeight;
        if (line >= lines.size()) return null;
        int[] cursor = {0};
        String[] link = {null};
        lines.get(line).accept((index, style, codePoint) -> {
            cursor[0] += font.width(net.minecraft.util.FormattedCharSequence.codepoint(codePoint, style));
            if (x >= cursor[0]) return true;
            link[0] = style.getInsertion();
            return false;
        });
        String target = link[0];
        if (target == null) return null;
        if (target.startsWith("term:")) return new Target.Term(target.substring(5));
        if (target.startsWith("role:")) return new Target.Role(target.substring(5));
        return null;
    }

    public static Component parse(String input) {
        MutableComponent result = Component.empty().withStyle(style -> style
            .withColor(ChatFormatting.DARK_GRAY).withoutShadow());
        for (var token : VeiledMarkup.parse(input).tokens()) {
            switch (token.kind()) {
                case TEXT -> result.append(token.visible());
                case TERM -> result.append(RoleBookTermStyle.style(GameTerm.require(token.id()), Component.literal(token.visible())));
                case CHANCE -> {
                    var chance = RoleBookChances.require(token.id());
                    result.append(Component.literal(token.visible()).withStyle(style -> style.withColor(ChatFormatting.GOLD)
                        .withInsertion("term:may")
                        .withHoverEvent(new HoverEvent.ShowText(Component.translatable("tooltip.veiled.chance",
                            chance.numerator(), chance.denominator())))));
                }
                case ROLE -> {
                    var role = net.methanium.veiled.client.setup.ClientBookReferenceState.role(token.id()).orElse(null);
                    if (role == null) {
                        result.append(token.visible());
                        break;
                    }
                    Component hover = Component.empty()
                        .append(net.methanium.veiled.client.presentation.VeiledRoleText.roleName(role))
                        .append("\n").append(net.methanium.veiled.client.presentation.VeiledRoleText.archetype(role))
                        .append(Component.literal(" · ")).append(net.methanium.veiled.client.presentation.VeiledRoleText.team(role))
                        .append("\n").append(Component.translatable("tooltip.veiled.role.open"));
                    result.append(Component.literal(token.visible()).withStyle(style -> style.withUnderlined(true)
                        .withInsertion("role:" + token.id())
                        .withHoverEvent(new HoverEvent.ShowText(hover))));
                }
            }
        }
        return result;
    }
}
