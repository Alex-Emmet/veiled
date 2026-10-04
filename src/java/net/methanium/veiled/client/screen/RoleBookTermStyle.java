package net.methanium.veiled.client.screen;

import net.methanium.veiled.text.GameTerm;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;

final class RoleBookTermStyle {
    private RoleBookTermStyle() {}

    static Component style(GameTerm term, Component visible) {
        return style(term, visible, null);
    }

    static Component style(GameTerm term, Component visible, Component actionHint) {
        ChatFormatting color = color(term);
        var tooltip = Component.empty()
            .append(Component.translatable(term.nameTranslationKey()).withStyle(color, ChatFormatting.BOLD))
            .append("\n")
            .append(Component.translatable(term.descriptionTranslationKey()).withStyle(ChatFormatting.GRAY));
        if (actionHint != null) tooltip.append("\n\n").append(actionHint.copy().withStyle(ChatFormatting.GRAY));
        return visible.copy().withStyle(style -> style.withColor(color)
            .withHoverEvent(new HoverEvent.ShowText(tooltip)));
    }

    private static ChatFormatting color(GameTerm term) {
        return switch (term) {
            case REGISTRATION, TRUE_IDENTITY, IN_PLAY, UNRELIABLE_INFORMATION, APPARENT_ROLE,
                 POSSIBLE_ROLE, DUD_ABILITY, POISONED, GRIMOIRE, ACTIVE_NIGHT_ABILITY, PASS,
                 SAFE_CLAIM, LINEAGE, ROLE_STATE, TINKERER_CHANCE, TINKERER_ANY_TIME -> ChatFormatting.DARK_PURPLE;
            case GOOD, SAFE, LIVING, RETURN_TO_LIFE, PROTECTION -> ChatFormatting.DARK_GREEN;
            case EVIL, INSTIGATOR_NIGHT_KILL, UNSTOPPABLE, EXECUTION, INSTIGATOR, SUCCESSION,
                 NIGHT_KILL, EVIL_NIGHT_KILL, REDIRECTION -> ChatFormatting.DARK_RED;
            case VILLAGER, NEIGHBOUR, ALIVE_NEIGHBOUR -> ChatFormatting.DARK_AQUA;
            case BURDENER -> ChatFormatting.GOLD;
            case ACCOMPLICE -> ChatFormatting.RED;
            case BASE_VOTE, VALID_YES_VOTE, PASSING_THRESHOLD, PLACEMENT_SCORE,
                 QUALIFY_FOR_EXECUTION_BOARD, EXECUTION_BOARD, NOMINATION, NOMINATOR, NOMINEE,
                 EFFECTIVE_VOTE -> ChatFormatting.BLUE;
            case DEAD -> ChatFormatting.DARK_GRAY;
        };
    }
}
