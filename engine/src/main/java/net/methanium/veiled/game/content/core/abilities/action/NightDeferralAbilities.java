package net.methanium.veiled.game.content.core.abilities.action;

import net.methanium.veiled.game.content.core.abilities.policy.*;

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

public final class NightDeferralAbilities {
    private NightDeferralAbilities() {}

    public static void registerIceWitch() {
        AbilityBuilders.nightAction("ice_witch_defer", TargetRules.NONE, TargetSpec.none(),
            context -> !context.session().nightDeferrals().receivingDeferredNight() && !context.session().nightDeferrals().active(),
            1, UseResetPolicy.NEVER, ActionPolicy.deferred(ResolutionStep.CONTROL)
                .withResolutionTiming(ResolutionTiming.NIGHT_LOCK), DysfunctionPolicy.NO_EFFECT, ActionVisibility.PRIVATE, (context, intent, out) -> {
                    out.causalFact(new net.methanium.veiled.game.mechanics.action.night.NightDeferralService.NightDeferred(context.session().round(), intent.actorId()));
                    out.publicNotice(new PublicNoticeEffect("public.veiled.ice_witch.title", "public.veiled.ice_witch.deferred",
                        context.session().playerName(intent.actorId())));
                    return true;
                });
    }
}
