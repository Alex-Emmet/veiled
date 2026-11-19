package net.methanium.veiled.game.content.core.abilities.event;

import net.methanium.veiled.game.content.core.abilities.policy.*;

import net.methanium.veiled.game.mechanics.death.rules.*;

import net.methanium.veiled.game.content.core.abilities.policy.AbilityBuilders;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.mechanics.ability.event.EventRules;
import net.methanium.veiled.game.mechanics.ability.policy.OwnerLifePolicy;
import net.methanium.veiled.game.mechanics.ability.policy.ResolutionStep;
import net.methanium.veiled.game.mechanics.action.effect.life.ProtectionEffect;
import net.methanium.veiled.game.mechanics.death.rules.LethalAttackScope;

public final class HostessProtection {
    private HostessProtection() {}

    public static void register() {
        AbilityBuilders.nightlyEvent("hostess_protection", EventRules.ANY,
            ResolutionStep.PROTECTION_AND_LETHAL, OwnerLifePolicy.ALIVE_ONLY, (context, intent, out) -> {
                var owner = context.session().player(intent.actorId());
                if (!owner.alive()) return true;
                var previous = context.session().seats().previousAlive(owner);
                var next = context.session().seats().nextAlive(owner);
                if (previous == null || next == null || previous.id().equals(next.id())) return true;
                if (previous.effectiveTeam() != Team.GOOD || next.effectiveTeam() != Team.GOOD) return true;
                out.protect(new ProtectionEffect(owner.id(), previous.id(), "hostess_protection", LethalAttackScope.EVIL_NIGHT_KILL));
                out.protect(new ProtectionEffect(owner.id(), next.id(), "hostess_protection", LethalAttackScope.EVIL_NIGHT_KILL));
                return true;
            });
    }
}
