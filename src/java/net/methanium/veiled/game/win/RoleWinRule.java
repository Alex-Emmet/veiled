package net.methanium.veiled.game.win;

import net.methanium.veiled.game.role.RoleEffectDudPolicy;

public record RoleWinRule(
    String id,
    String descriptionTranslationKey,
    WinPriority priority,
    WinRecipient recipient,
    WinRulePredicate predicate,
    RoleEffectDudPolicy dudPolicy
) {
    public RoleWinRule(String id, String descriptionTranslationKey, WinPriority priority,
            WinRecipient recipient, WinRulePredicate predicate) {
        this(id, descriptionTranslationKey, priority, recipient, predicate, RoleEffectDudPolicy.AFFECTED_BY_DUD);
    }
}
