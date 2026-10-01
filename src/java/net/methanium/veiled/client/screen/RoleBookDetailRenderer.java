package net.methanium.veiled.client.screen;

import java.util.ArrayList;
import java.util.List;

import net.methanium.veiled.client.VeiledRoleText;
import net.methanium.veiled.network.view.RolePublicView;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

final class RoleBookDetailRenderer {
    record Pages(List<FormattedCharSequence> heading, List<List<FormattedCharSequence>> body) {}

    Pages paginate(Font font, RolePublicView role, UiRect bounds) {
        int width = Math.max(1, bounds.width());
        List<FormattedCharSequence> heading = new ArrayList<>();
        heading.addAll(font.split(ink(VeiledRoleText.roleName(role).copy().withStyle(ChatFormatting.BOLD)), width));
        Component identity = Component.empty().append(VeiledRoleText.archetype(role))
            .append(Component.literal(" · ").withStyle(ChatFormatting.DARK_GRAY)).append(VeiledRoleText.team(role));
        heading.addAll(font.split(ink(identity), width));

        List<FormattedCharSequence> lines = new ArrayList<>();
        lines.addAll(font.split(ink(VeiledRoleText.timing(role)), width));
        appendBlock(lines, font, width, "screen.veiled.role.ability", role.ability());
        appendBlock(lines, font, width, "screen.veiled.role.after_death", role.afterDeath());
        lines.addAll(font.split(ink(Component.translatable("screen.veiled.role.complexity", role.complexity())), width));
        lines.addAll(font.split(ink(Component.translatable("screen.veiled.role.stability", role.stability())), width));
        Component mimicry = role.mimicry() < 0 ? Component.translatable("screen.veiled.role.not_applicable")
            : Component.literal(Integer.toString(role.mimicry()));
        lines.addAll(font.split(ink(Component.translatable("screen.veiled.role.mimicry", mimicry)), width));

        // At extremely small GUI sizes, paginate the heading too so no description lines are lost.
        int capacity = bounds.height() / font.lineHeight;
        if (capacity <= heading.size()) {
            lines.addAll(0, heading);
            heading.clear();
        }
        int bodySize = Math.max(1, capacity - heading.size());
        List<List<FormattedCharSequence>> body = new ArrayList<>();
        for (int offset = 0; offset < lines.size(); offset += bodySize) {
            body.add(List.copyOf(lines.subList(offset, Math.min(lines.size(), offset + bodySize))));
        }
        if (body.isEmpty()) body.add(List.of());
        return new Pages(List.copyOf(heading), List.copyOf(body));
    }

    private static Component ink(Component text) {
        return text.copy().withStyle(style -> (style.getColor() == null
            ? style.withColor(ChatFormatting.DARK_GRAY) : style).withoutShadow());
    }

    private static void appendBlock(List<FormattedCharSequence> lines, Font font, int width, String title, String key) {
        List<FormattedCharSequence> text = font.split(RoleBookText.translated(key), width);
        List<FormattedCharSequence> label = font.split(ink(Component.translatable(title).withStyle(ChatFormatting.BOLD)), width);
        lines.addAll(label);
        lines.addAll(text);
    }

    void extract(GuiGraphicsExtractor graphics, Font font, Pages pages, int page, UiRect bounds) {
        if (bounds.width() == 0 || bounds.height() == 0) return;
        int y = RoleBookTextRenderer.drawLines(graphics, font, pages.heading(), bounds.left(), bounds.top());
        RoleBookTextRenderer.drawLines(graphics, font, pages.body().get(page), bounds.left(), y);
    }
}
