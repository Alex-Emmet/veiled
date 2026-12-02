package net.methanium.veiled.game.content.core.abilities.event;

import java.util.TreeSet;
import java.util.UUID;
import net.methanium.veiled.game.content.core.abilities.policy.AbilityBuilders;
import net.methanium.veiled.game.content.core.roles.policies.CoreRoleParameters;
import net.methanium.veiled.game.knowledge.information.search.DomainSearch;
import net.methanium.veiled.game.mechanics.ability.availability.AbilityAvailability;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityEffect;
import net.methanium.veiled.game.mechanics.ability.event.EventRules;
import net.methanium.veiled.game.mechanics.ability.policy.OwnerLifePolicy;
import net.methanium.veiled.game.mechanics.ability.policy.ResolutionStep;
import net.methanium.veiled.game.mechanics.action.effect.life.ReviveEffect;
import net.methanium.veiled.game.mechanics.death.model.DeathRecord;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;

public final class ShabalothRevival {
    private ShabalothRevival() {}

    public static void register() {
        AbilityBuilders.nightlyEvent("shabaloth_revival", EventRules.ANY, ResolutionStep.POST_LETHAL,
            OwnerLifePolicy.ALIVE_ONLY, AbilityAvailability.NOT_FIRST_NIGHT, (AbilityEffect.Resumable) (context, intent, effects) -> {
                var session = context.session();
                var owner = session.player(intent.actorId());
                if (!owner.alive()) return ExactWork.completed(true);

                var ledger = session.ledger();
                int round = session.round();
                var seen = new TreeSet<UUID>();
                return DomainSearch.filter(ledger.deaths().iterator(), death -> {
                    var victim = death.victim();
                    if (death.round() >= round || session.player(victim).alive()
                            || ledger.latestDeath(victim).orElse(null) != death || !seen.add(victim)) {
                        return ExactWork.completed(false);
                    }
                    return DomainSearch.any(death.sources().iterator(), source ->
                        ExactWork.completed(owner.id().equals(source.actor()) && "shabaloth_kill".equals(source.abilityId())));
                }, DeathRecord::victim).map(eligible -> {
                    if (!eligible.isEmpty() && session.random().chance(CoreRoleParameters.SHABALOTH_REVIVE.asDouble())) {
                        effects.revive(new ReviveEffect(owner.id(), session.random().choose(eligible)));
                    }
                    return true;
                });
            });
    }
}
