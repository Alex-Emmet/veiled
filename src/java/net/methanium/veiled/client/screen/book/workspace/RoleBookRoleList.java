package net.methanium.veiled.client.screen.book.workspace;

import net.methanium.veiled.client.presentation.*;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.client.screen.widgets.UiRect;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import net.methanium.veiled.client.presentation.VeiledRoleText;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.network.view.reference.BookReferenceView;
import net.methanium.veiled.network.view.gameplay.publicview.RolePublicView;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.Font;
import net.minecraft.network.chat.Component;

final class RoleBookRoleList {
    private RoleBookRoleList() {}

    static List<RolePublicView> roles(BookReferenceView view, RoleArchetype chapter) {
        return view.roles().stream().filter(role -> role.archetype().equals(chapter.name()))
            .sorted(Comparator.comparing(role -> Component.translatable(role.name()).getString(), String.CASE_INSENSITIVE_ORDER))
            .toList();
    }

    static Component label(BookReferenceView view, RolePublicView role, boolean selected, int width) {
        Component name = VeiledRoleText.roleName(role);
        var eligibility = RoleBookEligibility.of(view, role.id());
        if (eligibility == RoleBookEligibility.REFERENCE_ONLY) name = name.copy().withStyle(ChatFormatting.STRIKETHROUGH);
        var label = selected ? name.copy().withStyle(ChatFormatting.BOLD) : name.copy();
        if (selected && width >= 80) label = Component.literal("› ").withStyle(ChatFormatting.DARK_GRAY).append(label);
        label.withStyle(style -> style.withoutShadow());
        return label.append(eligibility.suffix(width < 80));
    }

    static Component label(BookReferenceView view, RoleBookSection.Entry entry, boolean selected, Font font, UiRect bounds) {
        if (entry.sectionHeader()) {
            return Component.literal("  ").append(entry.title().copy().withStyle(ChatFormatting.DARK_PURPLE, ChatFormatting.BOLD))
                .withStyle(style -> style.withoutShadow());
        }
        var label = entry.role() != null ? label(view, entry.role(), selected, bounds.width()).copy() : entry.title().copy();
        if (entry.role() == null) {
            if (selected) label.withStyle(ChatFormatting.BOLD);
            if (selected && bounds.width() >= 80) label = Component.literal("› ").withStyle(ChatFormatting.DARK_GRAY).append(label);
        }
        int maxLines = Math.max(1, (bounds.height() - RoleBookLayout.SCREEN_MARGIN / 4) / font.lineHeight);
        String full = label.getString();
        int length = full.length();
        while (length > 0 && font.split(label, Math.max(1, bounds.width())).size() > maxLines) {
            length = full.offsetByCodePoints(length, -1);
            label = Component.literal(full.substring(0, length) + "…").setStyle(label.getStyle());
        }
        return label.withStyle(style -> style.withoutShadow());
    }

    static int height(BookReferenceView view, RoleBookSection.Entry entry, Font font, UiRect bounds) {
        // Measure the selected style so selecting a wrapped name cannot overflow the page.
        return Math.min(bounds.height(), font.split(label(view, entry, !entry.sectionHeader(), font, bounds), Math.max(1, bounds.width())).size()
            * font.lineHeight + RoleBookLayout.SCREEN_MARGIN / 4);
    }

    static List<List<RoleBookSection.Entry>> paginate(BookReferenceView view, List<RoleBookSection.Entry> roles, UiRect bounds, Font font) {
        List<List<RoleBookSection.Entry>> pages = new ArrayList<>();
        List<RoleBookSection.Entry> current = new ArrayList<>();
        int used = 0;
        for (int index = 0; index < roles.size(); index++) {
            var role = roles.get(index);
            int height = height(view, role, font, bounds);
            boolean keepHeaderWithNext = role.sectionHeader() && index + 1 < roles.size() && !current.isEmpty()
                && used + height + height(view, roles.get(index + 1), font, bounds) > bounds.height();
            if (!current.isEmpty() && (keepHeaderWithNext || used + height > bounds.height())) {
                pages.add(List.copyOf(current));
                current.clear();
                used = 0;
            }
            current.add(role);
            used += height;
        }
        if (!current.isEmpty()) pages.add(List.copyOf(current));
        if (pages.isEmpty()) pages.add(List.of());
        return List.copyOf(pages);
    }
}
