package net.methanium.veiled.client;

import java.util.Locale;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.methanium.veiled.network.view.RolePublicView;

public final class VeiledRoleText {
    private VeiledRoleText() {}

    public static ChatFormatting archetypeColor(String archetype) {
        return switch (archetype) {
            case "VILLAGER" -> ChatFormatting.AQUA;
            case "BURDENER" -> ChatFormatting.YELLOW;
            case "ACCOMPLICE" -> ChatFormatting.RED;
            case "INSTIGATOR" -> ChatFormatting.DARK_RED;
            default -> ChatFormatting.WHITE;
        };
    }

    public static ChatFormatting teamColor(String team) {
        return switch (team) {
            case "GOOD" -> ChatFormatting.GREEN;
            case "BAD" -> ChatFormatting.RED;
            default -> ChatFormatting.WHITE;
        };
    }

    public static MutableComponent roleName(RolePublicView role) {
        return Component.translatable(role.name()).withStyle(archetypeColor(role.archetype()));
    }

    public static MutableComponent archetype(RolePublicView role) {
        return Component.translatable("archetype.veiled." + role.archetype().toLowerCase(Locale.ROOT))
            .withStyle(archetypeColor(role.archetype()));
    }

    public static MutableComponent team(RolePublicView role) {
        return Component.translatable("team.veiled." + role.team().toLowerCase(Locale.ROOT))
            .withStyle(teamColor(role.team()));
    }

    public static MutableComponent timing(RolePublicView role) {
        return Component.translatable(role.timing()).withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD);
    }
}
