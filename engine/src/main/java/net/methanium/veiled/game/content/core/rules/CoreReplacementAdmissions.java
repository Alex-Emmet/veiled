package net.methanium.veiled.game.content.core.rules;

import java.util.Map;
import net.methanium.veiled.game.mechanics.ability.definition.MechanicalAbilityOwnership;
import net.methanium.veiled.game.mechanics.action.mutation.ReplacementAdmissionRule;

public final class CoreReplacementAdmissions {
    private CoreReplacementAdmissions() {}

    public static Map<String, ReplacementAdmissionRule> declarations() {
        return Map.of("snake_charmer_choose", (session, actor, replacement) ->
            MechanicalAbilityOwnership.ownsCurrent(actor, replacement.id()));
    }
}
