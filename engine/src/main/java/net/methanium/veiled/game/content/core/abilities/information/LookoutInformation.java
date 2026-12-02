package net.methanium.veiled.game.content.core.abilities.information;

import net.methanium.veiled.game.content.core.abilities.policy.*;

import net.methanium.veiled.game.knowledge.information.delivery.*;
import net.methanium.veiled.game.knowledge.information.domain.*;
import net.methanium.veiled.game.knowledge.information.publicmodel.*;
import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.session.state.*;


import net.methanium.veiled.game.content.core.abilities.policy.AbilityBuilders;
import net.methanium.veiled.game.content.core.abilities.policy.ActionPolicy;
import net.methanium.veiled.game.content.core.CoreStatuses;
import net.methanium.veiled.game.content.core.abilities.policy.CoreActionPolicies;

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

public final class LookoutInformation {
    private LookoutInformation() {}

    public static void registerLookout() {
        AbilityBuilders.nightAction("lookout_info", TargetRules.OTHER_LIVING_PLAYER,
            TargetSpec.player(net.methanium.veiled.game.mechanics.ability.target.TargetLifeRequirement.LIVING, false),
            AbilityAvailability.ALWAYS, 1, UseResetPolicy.NEVER, CoreActionPolicies.LOCKED_INFORMATION,
            net.methanium.veiled.game.mechanics.ability.policy.DysfunctionPolicy.UNRELIABLE_INFORMATION,
            (net.methanium.veiled.game.mechanics.ability.definition.AbilityEffect.Resumable) (context, intent, out) -> {
                UUID target = ((AbilityTarget.PlayerTarget) intent.target()).playerId();
                String truth = context.session().player(target).role().definition().id();
                var roles = CandidateRoles.ids(context.session()).stream().map(id ->
                    new LookoutInputs.RoleIdentity(id, context.session().content().role(id).team())).toList();
                return new LookoutTriples<List<String>>(roles, java.util.Set.of(truth), List::of).map(legal -> {
                    if (legal.isEmpty()) throw new IllegalStateException("Lookout has no legal role triple");
                    List<String> reading = context.session().random().shuffled(context.session().random().choose(legal));
                    out.observe(net.methanium.veiled.game.mechanics.action.effect.knowledge.ObservationRequest.modifiable(
                        intent.actorId(), InformationSubject.player(target), ObservationType.CUSTOM, InformationValue.roles(reading),
                        InformationRecipientPolicy.ALIVE_OR_DEAD, PublicInformationDomains.lookoutTriples(intent.actorId(), target)));
                    return true;
                });
            });
    }
}
