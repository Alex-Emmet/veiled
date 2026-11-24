package net.methanium.veiled.game.content.core.abilities.action;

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

public final class RegistrationIdentityAbilities {
    private RegistrationIdentityAbilities() {}

    public static void registerForger() {
        AbilityBuilders.requiredNightAction("forger_choose", (context, target) ->
                target instanceof AbilityTarget.PlayerRoleGuessTarget selected
                    && TargetRules.OTHER_LIVING_PLAYER.valid(context, new AbilityTarget.PlayerTarget(selected.player()))
                    && context.session().publicReachableRoleIds().contains(selected.roleId())
                    && context.session().content().role(selected.roleId()).team() == Team.GOOD,
            new TargetSpec(TargetInputKind.PLAYER_ROLE_GUESS, 1, 1, true, false),
            context -> new TargetSpec(TargetInputKind.PLAYER_ROLE_GUESS, 1, 1, true, false).withAllowedRoles(
                context.session().publicReachableRoleIds().stream().filter(id -> context.session().content().role(id).team() == Team.GOOD)
                    .collect(java.util.stream.Collectors.toSet())),
            AbilityAvailability.ALWAYS, 1, UseResetPolicy.EACH_NIGHT, ResolutionStep.INFORMATION_MODIFIERS,
            (context, intent, out) -> {
                var choice = (AbilityTarget.PlayerRoleGuessTarget) intent.target();
                var role = context.session().content().role(choice.roleId());
                out.causalFact(new AppliedRegistrationOverride(intent.actorId(), choice.player(), "forger_choose",
                    new RegistrationIdentity(role.id(), role.team(), role.archetype()), RegistrationPurpose.INFORMATION,
                    context.session().round(), context.session().round(), 100, null));
                return true;
            });
    }

    public static void registerMimicAttack() {
        AbilityBuilders.standardNightLethal("mimic_kill");
    }
}
