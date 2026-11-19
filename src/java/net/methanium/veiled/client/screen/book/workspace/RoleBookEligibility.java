package net.methanium.veiled.client.screen.book.workspace;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.network.view.reference.BookReferenceView;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;

enum RoleBookEligibility {
    GUARANTEED("guaranteed", "★", ChatFormatting.GOLD),
    POSSIBLE("possible", "◇", ChatFormatting.GRAY),
    REFERENCE_ONLY("reference", "○", ChatFormatting.GRAY);

    private final String id;
    private final String marker;
    private final ChatFormatting color;

    RoleBookEligibility(String id, String marker, ChatFormatting color) {
        this.id = id;
        this.marker = marker;
        this.color = color;
    }

    Component suffix(boolean compact) {
        return (compact ? Component.literal(" " + marker)
            : Component.translatable("role_book.veiled.eligibility." + id)).withStyle(color)
            .withStyle(style -> style.withStrikethrough(false));
    }

    Component tooltip() {
        return Component.translatable("role_book.veiled.eligibility." + id + ".tooltip");
    }

    static RoleBookEligibility of(BookReferenceView view, String roleId) {
        if (view.guaranteedRoleIds().contains(roleId)) return GUARANTEED;
        if (view.availableRoleIds().contains(roleId)) return POSSIBLE;
        return REFERENCE_ONLY;
    }
}
