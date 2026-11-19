package net.methanium.veiled.client.screen.book.workspace;

import net.methanium.veiled.client.presentation.*;

import net.methanium.veiled.client.screen.*;
import net.methanium.veiled.client.screen.book.reference.RoleBookText;
import net.methanium.veiled.client.screen.book.reference.RoleBookTextRenderer;

import net.methanium.veiled.client.screen.setup.roster.RoleScoreText;

import net.methanium.veiled.client.screen.widgets.UiRect;

import java.util.ArrayList;
import java.util.List;

import net.methanium.veiled.client.presentation.VeiledRoleText;
import net.methanium.veiled.network.view.gameplay.publicview.RolePublicView;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

final class RoleBookDetailRenderer {
    record Pages(List<FormattedCharSequence> heading, List<List<FormattedCharSequence>> body,
            List<RoleBookLinkHit> roleLinks) {}

    Pages paginate(Font font, RoleBookSection.Entry entry, UiRect bounds) {
        if (entry.role() != null) return paginate(font, entry.role(), bounds);
        int width = Math.max(1, bounds.width());
        var heading = new ArrayList<>(font.split(ink(entry.title().copy().withStyle(ChatFormatting.BOLD)), width));
        var lines = new ArrayList<>(font.split(RoleBookText.translated(entry.description()), width));
        return paginate(font, heading, lines, bounds);
    }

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
        lines.addAll(font.split(ink(RoleScoreText.metric("complexity", role.complexity())), width));
        lines.addAll(font.split(ink(RoleScoreText.metric("stability", role.stability())), width));
        Component mimicry = role.mimicry() < 0 || !role.team().equals("GOOD") ? Component.translatable("screen.veiled.role.not_applicable")
            : Component.literal(Integer.toString(role.mimicry()));
        lines.addAll(font.split(ink(RoleScoreText.metric("mimicry", mimicry)), width));
        return paginate(font, heading, lines, bounds);
    }

    private Pages paginate(Font font, List<FormattedCharSequence> heading, List<FormattedCharSequence> lines, UiRect bounds) {
        // At extremely small GUI sizes, paginate the heading too so no description lines are lost.
        int capacity = bounds.height() / font.lineHeight;
        boolean headingEmbedded = capacity <= heading.size();
        if (headingEmbedded) {
            lines.addAll(0, heading);
            heading.clear();
        }
        int bodySize = Math.max(1, capacity - heading.size());
        List<List<FormattedCharSequence>> body = new ArrayList<>();
        for (int offset = 0; offset < lines.size(); offset += bodySize) {
            body.add(List.copyOf(lines.subList(offset, Math.min(lines.size(), offset + bodySize))));
        }
        if (body.isEmpty()) body.add(List.of());
        List<RoleBookLinkHit> links = new ArrayList<>();
        for (int page = 0; page < body.size(); page++) {
            List<FormattedCharSequence> visible = new ArrayList<>(heading);
            visible.addAll(body.get(page));
            for (int line = 0; line < visible.size(); line++) {
                int pageIndex = page;
                int top = bounds.top() + line * font.lineHeight;
                int[] x = {bounds.left()};
                // Read the rendered styles, so links remain accurate across wrapping and formatting.
                visible.get(line).accept((index, style, codePoint) -> {
                    int charWidth = font.width(FormattedCharSequence.codepoint(codePoint, style));
                    String target = style.getInsertion();
                    if (target != null && target.startsWith("role:")) target = target.substring(5);
                    if (target != null) links.add(new RoleBookLinkHit(
                        new UiRect(x[0], top, x[0] + charWidth, top + font.lineHeight), target, pageIndex));
                    x[0] += charWidth;
                    return true;
                });
            }
        }
        return new Pages(List.copyOf(heading), List.copyOf(body), links);
    }

    private static Component ink(Component text) {
        return text.copy().withStyle(style -> (style.getColor() == null
            ? style.withColor(ChatFormatting.DARK_GRAY) : style).withoutShadow());
    }

    private static void appendBlock(List<FormattedCharSequence> lines,
            Font font, int width, String title, String key) {
        List<FormattedCharSequence> label = font.split(ink(Component.translatable(title).withStyle(ChatFormatting.BOLD)), width);
        lines.addAll(label);
        List<FormattedCharSequence> text = font.split(RoleBookText.translated(key), width);
        lines.addAll(text);
    }

    void extract(GuiGraphicsExtractor graphics, Font font, Pages pages, int page, UiRect bounds) {
        if (bounds.width() == 0 || bounds.height() == 0) return;
        int y = RoleBookTextRenderer.drawLines(graphics, font, pages.heading(), bounds.left(), bounds.top());
        RoleBookTextRenderer.drawLines(graphics, font, pages.body().get(page), bounds.left(), y);
    }

    RoleBookLinkHit roleLinkAt(Pages pages, int page, double x, double y) {
        return pages.roleLinks().stream().filter(link -> link.page() == page && link.bounds().contains(x, y))
            .findFirst().orElse(null);
    }
}
