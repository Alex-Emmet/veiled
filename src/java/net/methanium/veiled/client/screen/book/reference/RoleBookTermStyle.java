package net.methanium.veiled.client.screen.book.reference;

import net.methanium.veiled.presentation.text.GameTerm;
import net.methanium.veiled.presentation.text.VeiledMarkup;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;

public final class RoleBookTermStyle {
    private RoleBookTermStyle() {}

    public static Component style(GameTerm term, Component visible) {
        return style(term, visible, null);
    }

    public static Component style(GameTerm term, Component visible, Component actionHint) {
        ChatFormatting color = color(term);
        var tooltip = Component.empty()
            .append(Component.translatable(term.nameTranslationKey()).withStyle(color, ChatFormatting.BOLD))
            .append("\n")
            .append(Component.literal(VeiledMarkup.parse(Component.translatable(term.descriptionTranslationKey()).getString())
                .plainText()).withStyle(ChatFormatting.GRAY));
        if (actionHint != null) tooltip.append("\n\n").append(actionHint.copy().withStyle(ChatFormatting.GRAY));
        return visible.copy().withStyle(style -> style.withColor(color)
            .withInsertion("term:" + term.id())
            .withHoverEvent(new HoverEvent.ShowText(tooltip)));
    }

    public static ChatFormatting color(GameTerm term) {
        return switch (term) {
            case GOOD, GOOD_VICTORY, SAFE, LIVING, RETURN_TO_LIFE, PROTECTION -> ChatFormatting.DARK_GREEN;
            case EVIL, INSTIGATOR_NIGHT_KILL, UNSTOPPABLE, EXECUTION, INSTIGATOR, SUCCESSION,
                 NIGHT_KILL, EVIL_NIGHT_KILL, REDIRECTION, EVIL_VICTORY -> ChatFormatting.DARK_RED;
            case VILLAGER, NEIGHBOUR, ALIVE_NEIGHBOUR -> ChatFormatting.DARK_AQUA;
            case BURDENER -> ChatFormatting.GOLD;
            case ACCOMPLICE -> ChatFormatting.RED;
            case BASE_VOTE, VALID_YES_VOTE, PASSING_THRESHOLD, PLACEMENT_SCORE,
                 QUALIFY_FOR_EXECUTION_BOARD, EXECUTION_BOARD, NOMINATION, NOMINATOR, NOMINEE,
                 EFFECTIVE_VOTE -> ChatFormatting.BLUE;
            case DEAD, NEUTRAL -> ChatFormatting.DARK_GRAY;
            default -> ChatFormatting.DARK_PURPLE;
        };
    }
}
