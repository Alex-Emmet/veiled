package net.methanium.veiled.game.mechanics.win.rules;

import net.methanium.veiled.game.mechanics.win.model.*;

import net.methanium.veiled.game.content.role.definition.RoleEffectDudPolicy;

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
