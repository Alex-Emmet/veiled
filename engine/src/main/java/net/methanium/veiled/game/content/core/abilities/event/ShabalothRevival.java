package net.methanium.veiled.game.content.core.abilities.event;

import net.methanium.veiled.game.content.core.abilities.policy.*;

import net.methanium.veiled.game.content.core.abilities.policy.AbilityBuilders;
import net.methanium.veiled.game.content.core.roles.policies.CoreRoleParameters;
import net.methanium.veiled.game.mechanics.ability.availability.AbilityAvailability;
import net.methanium.veiled.game.mechanics.ability.event.EventRules;
import net.methanium.veiled.game.mechanics.ability.policy.OwnerLifePolicy;
import net.methanium.veiled.game.mechanics.ability.policy.ResolutionStep;
import net.methanium.veiled.game.mechanics.action.effect.life.ReviveEffect;

public final class ShabalothRevival {
    private ShabalothRevival() {}

    public static void register() {
        AbilityBuilders.nightlyEvent("shabaloth_revival", EventRules.ANY, ResolutionStep.POST_LETHAL,
            OwnerLifePolicy.ALIVE_ONLY, AbilityAvailability.NOT_FIRST_NIGHT, (context, intent, effects) -> {
                var owner = context.session().player(intent.actorId());
                if (!owner.alive()) return true;
                var eligible = context.session().ledger().deaths().stream()
                    .filter(death -> death.round() < context.session().round())
                    .filter(death -> !context.session().player(death.victim()).alive())
                    .filter(death -> context.session().ledger().latestDeath(death.victim())
                        .filter(current -> current == death).isPresent())
                    .filter(death -> death.sources().stream().anyMatch(source -> owner.id().equals(source.actor())
                        && "shabaloth_kill".equals(source.abilityId())))
                    .map(death -> death.victim()).distinct().toList();
                if (!eligible.isEmpty() && context.session().random().chance(CoreRoleParameters.SHABALOTH_REVIVE.asDouble())) {
                    effects.revive(new ReviveEffect(owner.id(), context.session().random().choose(eligible)));
                }
                return true;
            });
    }
}
