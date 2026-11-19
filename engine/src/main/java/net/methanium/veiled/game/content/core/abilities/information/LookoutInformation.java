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
            (context, intent, out) -> {
                UUID target = ((AbilityTarget.PlayerTarget) intent.target()).playerId();
                String truth = context.session().player(target).role().definition().id();
                List<List<String>> legal = truthfulLookoutTriples(context.session(), truth);
                if (legal.isEmpty()) throw new IllegalStateException("Lookout has no legal role triple");
                List<String> reading = context.session().random().shuffled(context.session().random().choose(legal));
                out.observe(net.methanium.veiled.game.mechanics.action.effect.knowledge.ObservationRequest.modifiable(intent.actorId(),
                    net.methanium.veiled.game.knowledge.information.value.InformationSubject.player(target),
                    net.methanium.veiled.game.knowledge.information.delivery.ObservationType.CUSTOM,
                    net.methanium.veiled.game.knowledge.information.value.InformationValue.roles(reading),
                    net.methanium.veiled.game.knowledge.information.delivery.InformationRecipientPolicy.ALIVE_OR_DEAD,
                    net.methanium.veiled.game.knowledge.information.domain.PublicInformationDomains.lookoutTriples(intent.actorId(), target)));
                return true;
            });
    }

    private static List<List<String>> truthfulLookoutTriples(net.methanium.veiled.game.session.state.GameSession session,
            String trueRole) {
        List<String> roles = net.methanium.veiled.game.knowledge.information.publicmodel.CandidateRoles.ids(session);
        List<List<String>> result = new java.util.ArrayList<>();
        for (int first = 0; first < roles.size(); first++) {
            for (int second = first + 1; second < roles.size(); second++) {
                for (int third = second + 1; third < roles.size(); third++) {
                    List<String> triple = List.of(roles.get(first), roles.get(second), roles.get(third));
                    if (!triple.contains(trueRole)) continue;
                    boolean good = triple.stream().map(session.content()::role).anyMatch(role -> role.team() == Team.GOOD);
                    boolean bad = triple.stream().map(session.content()::role).anyMatch(role -> role.team() == Team.BAD);
                    if (good && bad) result.add(triple);
                }
            }
        }
        return List.copyOf(result);
    }
}
