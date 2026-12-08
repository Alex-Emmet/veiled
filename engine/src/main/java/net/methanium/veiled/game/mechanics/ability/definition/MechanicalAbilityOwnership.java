package net.methanium.veiled.game.mechanics.ability.definition;

import net.methanium.veiled.game.participant.player.GamePlayer;

public final class MechanicalAbilityOwnership {
    private MechanicalAbilityOwnership() {}

    public static boolean ownsCurrent(GamePlayer actor, String abilityId) {
        return actor.abilities().stream().anyMatch(ability -> ability.definition().id().equals(abilityId)
            && ability.nature() == AbilityNature.MECHANICAL && ability.roleGeneration() == actor.roleGeneration());
    }
}
