package net.methanium.veiled.game.win;

public record RoleWinRule(
    String id,
    String descriptionTranslationKey,
    WinPriority priority,
    WinRecipient recipient,
    WinRulePredicate predicate
) {}
