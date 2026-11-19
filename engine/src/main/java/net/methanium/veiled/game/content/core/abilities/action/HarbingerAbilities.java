package net.methanium.veiled.game.content.core.abilities.action;

import net.methanium.veiled.game.content.core.abilities.policy.*;

import net.methanium.veiled.game.mechanics.death.model.*;

import net.methanium.veiled.game.content.core.roles.state.HarbingerCommitments;

import net.methanium.veiled.game.content.core.abilities.policy.AbilityBuilders;
import net.methanium.veiled.game.content.core.abilities.policy.ActionPolicy;



import net.methanium.veiled.game.mechanics.ability.availability.AbilityAvailability;
import net.methanium.veiled.game.mechanics.ability.policy.ActionVisibility;
import net.methanium.veiled.game.mechanics.ability.policy.ActionWindow;
import net.methanium.veiled.game.mechanics.ability.policy.DysfunctionPolicy;
import net.methanium.veiled.game.mechanics.ability.policy.ResolutionStep;
import net.methanium.veiled.game.mechanics.ability.policy.ResolutionTiming;
import net.methanium.veiled.game.mechanics.ability.policy.UseResetPolicy;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.ability.target.TargetRules;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;

import net.methanium.veiled.game.mechanics.action.effect.knowledge.KnowledgeGrant;
import net.methanium.veiled.game.mechanics.action.effect.knowledge.PublicNoticeEffect;
import net.methanium.veiled.game.mechanics.action.effect.life.LethalAttempt;
import net.methanium.veiled.game.mechanics.action.effect.life.LethalPolicy;

import net.methanium.veiled.game.mechanics.action.*;
import net.methanium.veiled.game.mechanics.death.model.AttackKind;

public final class HarbingerAbilities {
    private HarbingerAbilities() {}

    public static void registerMark() {
        AbilityBuilders.requiredNightAction("harbinger_mark", TargetRules.LIVING_PLAYER, TargetSpec.player(true, true),
            AbilityAvailability.ALWAYS, 1, UseResetPolicy.EACH_NIGHT, ResolutionStep.CONTROL, (context, intent, out) -> {
                out.causalFact(new HarbingerCommitments.HarbingerMark(intent.actorId(),
                    ((AbilityTarget.PlayerTarget) intent.target()).playerId(), context.session().round(), context.player(intent.actorId()).roleGeneration()));
                return true;
            });
    }

    public static void registerAttack() {
        AbilityBuilders.requiredNightAction("harbinger_kill", TargetRules.LIVING_PLAYER, TargetSpec.player(true, true),
            context -> HarbingerCommitments.attackMark(context.session(), context.actor()).isPresent(), 1, UseResetPolicy.EACH_NIGHT,
            ResolutionStep.PROTECTION_AND_LETHAL, (context, intent, out) -> {
                var target = ((AbilityTarget.PlayerTarget) intent.target()).playerId();
                boolean marked = context.session().selectedRoles().facts(HarbingerCommitments.HarbingerAttackLocked.class).stream()
                    .filter(locked -> locked.executionId().equals(context.executionId()) && locked.holder().equals(intent.actorId())
                        && locked.roleGeneration() == context.player(intent.actorId()).roleGeneration())
                    .anyMatch(locked -> locked.mark().target().equals(target));
                out.lethal(new LethalAttempt(intent.actorId(), target, "harbinger_kill", AttackKind.DEMON_NIGHT_KILL,
                    marked ? LethalPolicy.UNSTOPPABLE : LethalPolicy.NORMAL));
                return true;
            });
    }
}
