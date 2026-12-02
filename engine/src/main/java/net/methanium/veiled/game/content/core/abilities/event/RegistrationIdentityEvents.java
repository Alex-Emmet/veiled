package net.methanium.veiled.game.content.core.abilities.event;

import net.methanium.veiled.game.content.core.abilities.policy.*;

import net.methanium.veiled.game.content.core.abilities.policy.AbilityBuilders;
import net.methanium.veiled.game.content.core.abilities.policy.ActionPolicy;

import net.methanium.veiled.game.mechanics.ability.availability.AbilityAvailability;
import net.methanium.veiled.game.mechanics.ability.event.AbilityTrigger;
import net.methanium.veiled.game.mechanics.ability.event.EventRules;
import net.methanium.veiled.game.mechanics.ability.policy.OwnerLifePolicy;
import net.methanium.veiled.game.mechanics.ability.policy.ResolutionStep;
import net.methanium.veiled.game.mechanics.ability.policy.UseResetPolicy;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.ability.target.TargetInputKind;
import net.methanium.veiled.game.mechanics.ability.target.TargetRules;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;

import net.methanium.veiled.game.mechanics.event.GameEvent;
import net.methanium.veiled.game.knowledge.information.registration.*;
import net.methanium.veiled.game.content.role.definition.Team;

public final class RegistrationIdentityEvents {
    private RegistrationIdentityEvents() {}

    public static void registerMimicDisguise() {
        AbilityBuilders.eventTrigger("mimic_disguise", AbilityTrigger.ON_DEATH_BATCH, EventRules.ANY,
            OwnerLifePolicy.ALIVE_OR_DEAD, -1, UseResetPolicy.NEVER, (context, intent, out) -> {
                if (!(context.event() instanceof GameEvent.DeathsFinalized batch)) return false;
                var death = batch.deaths().stream().filter(record -> record.victimRole() != null)
                    .filter(record -> record.sources().stream().anyMatch(source -> source.actor().equals(intent.actorId())
                        && source.abilityId().equals("mimic_kill")))
                    .min(java.util.Comparator.comparingInt(record -> context.session().player(record.victim()).seatIndex()));
                if (death.isEmpty()) return true;
                var identity = death.get().victimRole();
                out.causalFact(new AppliedRegistrationOverride(intent.actorId(), intent.actorId(), "mimic_disguise",
                    new RegistrationIdentity(identity.roleId(), identity.team(), identity.archetype()), RegistrationPurpose.INFORMATION,
                    context.session().round(), Integer.MAX_VALUE, 50, context.player(intent.actorId()).roleGeneration()));
                return true;
            });
    }
}
