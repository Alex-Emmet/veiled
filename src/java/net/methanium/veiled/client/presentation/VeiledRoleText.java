package net.methanium.veiled.client.presentation;

import net.methanium.veiled.client.*;

import java.util.Locale;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.methanium.veiled.network.view.gameplay.publicview.RolePublicView;

public final class VeiledRoleText {
    private VeiledRoleText() {}

    public static ChatFormatting archetypeColor(String archetype) {
        return switch (archetype) {
            case "VILLAGER" -> ChatFormatting.DARK_AQUA;
            case "BURDENER" -> ChatFormatting.GOLD;
            case "ACCOMPLICE" -> ChatFormatting.RED;
            case "INSTIGATOR" -> ChatFormatting.DARK_RED;
            case "NEUTRAL" -> ChatFormatting.DARK_GRAY;
            default -> ChatFormatting.WHITE;
        };
    }

    public static ChatFormatting teamColor(String team) {
        return switch (team) {
            case "GOOD" -> ChatFormatting.DARK_GREEN;
            case "BAD" -> ChatFormatting.RED;
            default -> ChatFormatting.WHITE;
        };
    }

    public static MutableComponent roleName(RolePublicView role) {
        return Component.translatable(role.name()).withStyle(archetypeColor(displayArchetype(role)));
    }

    public static String displayArchetype(RolePublicView role) {
        return net.methanium.veiled.game.content.role.definition.RoleDisplay.archetype(role.id(), role.archetype());
    }

    public static MutableComponent archetype(RolePublicView role) {
        return Component.translatable("archetype.veiled." + displayArchetype(role).toLowerCase(Locale.ROOT))
            .withStyle(archetypeColor(displayArchetype(role)));
    }

    public static MutableComponent team(RolePublicView role) {
        return Component.translatable("team.veiled." + role.team().toLowerCase(Locale.ROOT))
            .withStyle(teamColor(role.team()));
    }

    public static MutableComponent timing(RolePublicView role) {
        return Component.translatable(role.timing()).withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD);
    }
}
