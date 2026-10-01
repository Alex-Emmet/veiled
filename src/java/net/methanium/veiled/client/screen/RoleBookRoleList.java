package net.methanium.veiled.client.screen;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import net.methanium.veiled.client.VeiledRoleText;
import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.network.view.BookReferenceView;
import net.methanium.veiled.network.view.RolePublicView;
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

    static Component label(RolePublicView role, boolean selected) {
        Component name = VeiledRoleText.roleName(role);
        return (selected ? Component.literal("› ").withStyle(ChatFormatting.DARK_GRAY)
            .append(name.copy().withStyle(ChatFormatting.BOLD)) : name.copy()).withStyle(style -> style.withoutShadow());
    }

    static int height(RolePublicView role, Font font, int width) {
        // Reserve the selection prefix on every row so selecting a wrapped name cannot overflow the page.
        return font.split(label(role, true), Math.max(1, width)).size() * font.lineHeight + RoleBookLayout.SCREEN_MARGIN / 4;
    }

    static List<List<RolePublicView>> paginate(List<RolePublicView> roles, UiRect bounds, Font font) {
        List<List<RolePublicView>> pages = new ArrayList<>();
        List<RolePublicView> current = new ArrayList<>();
        int used = 0;
        for (RolePublicView role : roles) {
            int height = height(role, font, bounds.width());
            if (!current.isEmpty() && used + height > bounds.height()) {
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
