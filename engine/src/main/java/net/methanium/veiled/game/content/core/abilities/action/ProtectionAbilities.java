package net.methanium.veiled.game.content.core.abilities.action;

import net.methanium.veiled.game.content.core.abilities.policy.*;

import net.methanium.veiled.game.mechanics.death.rules.*;


import net.methanium.veiled.game.content.core.abilities.policy.AbilityBuilders;
import net.methanium.veiled.game.content.core.abilities.policy.ActionPolicy;
import net.methanium.veiled.game.content.core.CoreStatuses;

import java.util.List;
import java.util.UUID;

import net.methanium.veiled.game.mechanics.ability.availability.AbilityAvailability;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.ability.event.AbilityTrigger;
import net.methanium.veiled.game.mechanics.ability.event.EventRules;
import net.methanium.veiled.game.mechanics.ability.policy.OwnerLifePolicy;
import net.methanium.veiled.game.mechanics.ability.policy.ResolutionStep;
import net.methanium.veiled.game.mechanics.ability.target.TargetRules;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;
import net.methanium.veiled.game.mechanics.ability.policy.UseResetPolicy;
import net.methanium.veiled.game.mechanics.action.effect.life.ProtectionEffect;
import net.methanium.veiled.game.mechanics.action.effect.status.StatusApplication;
import net.methanium.veiled.game.mechanics.action.effect.life.ScheduledLethalCommitment;
import net.methanium.veiled.game.mechanics.action.effect.life.ExecutionWinCommitment;
import net.methanium.veiled.game.mechanics.action.effect.life.ExecutionPardonCommitment;
import net.methanium.veiled.game.mechanics.death.rules.LethalAttackScope;
import net.methanium.veiled.game.mechanics.event.GameEvent;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.mechanics.status.StatusLifetime;

public final class ProtectionAbilities {
    private ProtectionAbilities() {}

    public static void registerTaster() {
        AbilityBuilders.requiredNightAction("taster_choose", TargetRules.OTHER_LIVING_PLAYER,
            TargetSpec.player(true, false), AbilityAvailability.ALWAYS, 1, UseResetPolicy.EACH_NIGHT,
            ResolutionStep.PROTECTION_AND_LETHAL, (context, intent, out) -> {
                UUID actor = intent.actorId();
                UUID target = ((AbilityTarget.PlayerTarget) intent.target()).playerId();
                UUID poisoned = context.session().random().choose(List.of(actor, target));
                UUID protectedPlayer = poisoned.equals(actor) ? target : actor;
                out.status(new StatusApplication(actor, poisoned, CoreStatuses.POISONED, 1,
                    new StatusLifetime.EndOfDay(context.session().round() + 1)));
                out.protect(new ProtectionEffect(actor, protectedPlayer, "taster_choose", LethalAttackScope.EVIL_NIGHT_KILL));
                return true;
            });
    }

    public static void registerInnkeeper() {
        AbilityBuilders.requiredNightAction("innkeeper_choose", TargetRules.exactlyLivingPlayers(2, false),
            TargetSpec.exactlyPlayers(2, net.methanium.veiled.game.mechanics.ability.target.TargetLifeRequirement.LIVING, false),
            net.methanium.veiled.game.mechanics.ability.target.TargetSpecResolver.excludingThirdConsecutiveSelection(
                TargetSpec.exactlyPlayers(2, net.methanium.veiled.game.mechanics.ability.target.TargetLifeRequirement.LIVING, false)),
            AbilityAvailability.ALWAYS, 1, UseResetPolicy.EACH_NIGHT,
            ActionPolicy.deferred(ResolutionStep.PROTECTION_AND_LETHAL).withTargetValidation(
                net.methanium.veiled.game.mechanics.ability.policy.TargetValidationPolicy.SELECTION_ONLY),
            (context, intent, out) -> {
                List<UUID> targets = ((AbilityTarget.PlayerListTarget) intent.target()).players();
                UUID poisoned = context.session().random().choose(targets);
                for (UUID target : targets) {
                    if (!context.session().player(target).alive()) continue;
                    out.protect(new ProtectionEffect(intent.actorId(), target,
                        "innkeeper_choose", LethalAttackScope.NIGHT_KILL));
                }
                if (context.session().player(poisoned).alive()) {
                    out.status(new StatusApplication(intent.actorId(), poisoned, CoreStatuses.POISONED, 1,
                        new StatusLifetime.EndOfDay(context.session().round() + 1)));
                }
                return true;
            });
    }

    public static void registerBodyguard() {
        AbilityBuilders.requiredNightAction("bodyguard_guard", TargetRules.OTHER_LIVING_PLAYER,
            TargetSpec.player(true, false),
            net.methanium.veiled.game.mechanics.ability.target.TargetSpecResolver.excludingThirdConsecutiveSelection(TargetSpec.player(true, false)),
            AbilityAvailability.ALWAYS, 1, UseResetPolicy.EACH_NIGHT,
            ResolutionStep.PROTECTION_AND_LETHAL, (context, intent, out) -> {
                UUID protectedPlayer = ((AbilityTarget.PlayerTarget) intent.target()).playerId();
                out.redirectLethal(new net.methanium.veiled.game.mechanics.action.effect.life.LethalRedirectEffect(
                    intent.actorId(), protectedPlayer, intent.actorId(), "bodyguard_guard",
                    LethalAttackScope.INSTIGATOR_NIGHT_KILL));
                return true;
            });
    }

    public static void registerPardoner() {
        AbilityBuilders.requiredNightAction("pardoner_choose", TargetRules.OTHER_LIVING_PLAYER,
            TargetSpec.player(true, false), AbilityAvailability.ALWAYS, 1, UseResetPolicy.EACH_NIGHT,
            ResolutionStep.CONTROL, (context, intent, out) -> {
                UUID target = ((AbilityTarget.PlayerTarget) intent.target()).playerId();
                out.status(new StatusApplication(intent.actorId(), target, CoreStatuses.PARDONER_PROTECTION, 1,
                    new StatusLifetime.EndOfDay(context.session().round() + 1)));
                out.executionPardon(new ExecutionPardonCommitment(target, context.session().round() + 1));
                return true;
            });
    }
}
