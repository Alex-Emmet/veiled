package net.methanium.veiled.client.screen;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import net.methanium.veiled.client.VeiledRoleText;
import net.methanium.veiled.network.view.RolePublicView;
import net.methanium.veiled.text.VeiledMarkup;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

final class RoleBookDetailRenderer {
    record Pages(List<FormattedCharSequence> heading, List<List<FormattedCharSequence>> body,
            List<RoleBookLinkHit> roleLinks) {}
    private record PendingLink(int line, int x, int width, String roleId) {}
    private static final Pattern ROLE_MARKUP = Pattern.compile("\\[\\[role:([a-z0-9_]+)\\|([^]]+)]]");

    Pages paginate(Font font, RolePublicView role, UiRect bounds) {
        int width = Math.max(1, bounds.width());
        List<FormattedCharSequence> heading = new ArrayList<>();
        heading.addAll(font.split(ink(VeiledRoleText.roleName(role).copy().withStyle(ChatFormatting.BOLD)), width));
        Component identity = Component.empty().append(VeiledRoleText.archetype(role))
            .append(Component.literal(" · ").withStyle(ChatFormatting.DARK_GRAY)).append(VeiledRoleText.team(role));
        heading.addAll(font.split(ink(identity), width));

        List<FormattedCharSequence> lines = new ArrayList<>();
        List<PendingLink> pendingLinks = new ArrayList<>();
        lines.addAll(font.split(ink(VeiledRoleText.timing(role)), width));
        appendBlock(lines, pendingLinks, font, width, "screen.veiled.role.ability", role.ability());
        appendBlock(lines, pendingLinks, font, width, "screen.veiled.role.after_death", role.afterDeath());
        lines.addAll(font.split(ink(RoleScoreText.metric("complexity", role.complexity())), width));
        lines.addAll(font.split(ink(RoleScoreText.metric("stability", role.stability())), width));
        Component mimicry = role.mimicry() < 0 || !role.team().equals("GOOD") ? Component.translatable("screen.veiled.role.not_applicable")
            : Component.literal(Integer.toString(role.mimicry()));
        lines.addAll(font.split(ink(RoleScoreText.metric("mimicry", mimicry)), width));

        // At extremely small GUI sizes, paginate the heading too so no description lines are lost.
        int capacity = bounds.height() / font.lineHeight;
        boolean headingEmbedded = capacity <= heading.size();
        if (headingEmbedded) {
            int headingLines = heading.size();
            lines.addAll(0, heading);
            for (int index = 0; index < pendingLinks.size(); index++) {
                PendingLink link = pendingLinks.get(index);
                pendingLinks.set(index, new PendingLink(link.line() + headingLines, link.x(), link.width(), link.roleId()));
            }
            heading.clear();
        }
        int bodySize = Math.max(1, capacity - heading.size());
        List<List<FormattedCharSequence>> body = new ArrayList<>();
        for (int offset = 0; offset < lines.size(); offset += bodySize) {
            body.add(List.copyOf(lines.subList(offset, Math.min(lines.size(), offset + bodySize))));
        }
        if (body.isEmpty()) body.add(List.of());
        int headingOffset = headingEmbedded ? 0 : heading.size();
        List<RoleBookLinkHit> links = pendingLinks.stream().map(link -> {
            int page = link.line() / bodySize;
            int lineInPage = link.line() % bodySize;
            int pageHeadingOffset = headingOffset;
            return new RoleBookLinkHit(new UiRect(bounds.left() + link.x(),
                bounds.top() + (lineInPage + pageHeadingOffset) * font.lineHeight,
                bounds.left() + link.x() + link.width(),
                bounds.top() + (lineInPage + pageHeadingOffset + 1) * font.lineHeight), link.roleId(), page);
        }).toList();
        return new Pages(List.copyOf(heading), List.copyOf(body), links);
    }

    private static Component ink(Component text) {
        return text.copy().withStyle(style -> (style.getColor() == null
            ? style.withColor(ChatFormatting.DARK_GRAY) : style).withoutShadow());
    }

    private static void appendBlock(List<FormattedCharSequence> lines, List<PendingLink> links,
            Font font, int width, String title, String key) {
        String localized = Component.translatable(key).getString();
        List<FormattedCharSequence> label = font.split(ink(Component.translatable(title).withStyle(ChatFormatting.BOLD)), width);
        lines.addAll(label);
        int blockStart = lines.size();
        List<FormattedCharSequence> text = font.split(RoleBookText.translated(key), width);
        var matcher = ROLE_MARKUP.matcher(localized);
        while (matcher.find()) {
            String before = VeiledMarkup.parse(localized.substring(0, matcher.start())).plainText();
            int prefixWidth = 0;
            int prefixLines = 0;
            for (var sequence : font.split(Component.literal(before), width)) {
                prefixLines++;
                prefixWidth = font.width(sequence);
            }
            if (prefixLines == 0) prefixLines = 1;
            String visible = matcher.group(2);
            int linkWidth = font.width(visible);
            links.add(new PendingLink(blockStart + prefixLines - 1, prefixWidth, linkWidth, matcher.group(1)));
        }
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
