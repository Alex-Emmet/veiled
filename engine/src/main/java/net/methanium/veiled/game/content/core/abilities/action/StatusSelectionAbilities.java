package net.methanium.veiled.game.content.core.abilities.action;

import net.methanium.veiled.game.content.core.abilities.policy.*;

import net.methanium.veiled.game.mechanics.death.model.*;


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

public final class StatusSelectionAbilities {
    private StatusSelectionAbilities() {}

    public static void registerFearmonger() {
        AbilityBuilders.requiredNightAction("fearmonger_choose", TargetRules.LIVING_PLAYER,
            TargetSpec.player(true, false), AbilityAvailability.ALWAYS, 1, UseResetPolicy.EACH_NIGHT,
            ResolutionStep.CONTROL, (context, intent, out) -> {
                UUID target = ((AbilityTarget.PlayerTarget) intent.target()).playerId();
                out.status(new StatusApplication(intent.actorId(), target, CoreStatuses.FEARMONGER_MARK, 1,
                    new StatusLifetime.EndOfDay(context.session().round() + 1)));
                return true;
            });
    }

    public static void registerAdder() {
        AbilityBuilders.requiredNightAction("adder_poison", TargetRules.LIVING_PLAYER,
            TargetSpec.player(true, false), AbilityAvailability.ALWAYS, 1, UseResetPolicy.EACH_NIGHT,
            ResolutionStep.INFORMATION_MODIFIERS, (context, intent, out) -> {
                UUID target = ((AbilityTarget.PlayerTarget) intent.target()).playerId();
                var poison = new StatusApplication(intent.actorId(), target, CoreStatuses.POISONED, 1,
                    new StatusLifetime.AfterNightStep(context.session().round() + 1, ResolutionStep.PROTECTION_AND_LETHAL));
                out.status(poison);
                out.scheduleLethal(new ScheduledLethalCommitment(target, context.session().round() + 1,
                    ResolutionStep.PROTECTION_AND_LETHAL, net.methanium.veiled.game.mechanics.death.model.AttackKind.DEMON_NIGHT_KILL,
                    net.methanium.veiled.game.mechanics.action.effect.life.LethalPolicy.NORMAL, poison));
                return true;
            });
    }
}
