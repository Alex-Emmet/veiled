package net.methanium.veiled.game.content.core.abilities.information;

import net.methanium.veiled.game.content.core.abilities.policy.*;

import net.methanium.veiled.game.knowledge.information.delivery.*;
import net.methanium.veiled.game.knowledge.information.domain.*;
import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.content.core.abilities.policy.AbilityBuilders;
import net.methanium.veiled.game.content.core.abilities.policy.CoreActionPolicies;

import net.methanium.veiled.game.content.core.roles.policies.CoreRoleParameters;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.mechanics.ability.availability.AbilityAvailability;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.ability.event.AbilityTrigger;
import net.methanium.veiled.game.mechanics.ability.policy.DysfunctionPolicy;
import net.methanium.veiled.game.mechanics.ability.target.TargetLifeRequirement;
import net.methanium.veiled.game.mechanics.ability.target.TargetRules;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;
import net.methanium.veiled.game.mechanics.ability.policy.UseResetPolicy;
import net.methanium.veiled.game.mechanics.action.effect.knowledge.KnowledgeGrant;
import net.methanium.veiled.game.mechanics.action.effect.knowledge.ObservationRequest;
import net.methanium.veiled.game.mechanics.action.resolution.ResolutionAccumulator;
import net.methanium.veiled.game.history.action.AbilityDecisionRecord;
import net.methanium.veiled.game.knowledge.information.domain.InformationDomain;
import net.methanium.veiled.game.knowledge.information.domain.InformationDomains;
import net.methanium.veiled.game.knowledge.information.delivery.InformationRecipientPolicy;
import net.methanium.veiled.game.knowledge.information.value.InformationSubject;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.knowledge.information.delivery.KnowledgeEntry;
import net.methanium.veiled.game.knowledge.information.delivery.ObservationType;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.RoleDefinition;
import net.methanium.veiled.game.content.role.definition.Team;

public final class StartingRoleInformation {
    private StartingRoleInformation() {}

    public static void registerSteward() {
        AbilityBuilders.startInfo("steward_info", DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, out) -> {
            var good = context.session().playersBySeat().stream().filter(player -> !player.id().equals(intent.actorId()))
                .filter(player -> context.registration().resolve(player.id()).team() == Team.GOOD).toList();
            if (good.isEmpty()) throw new IllegalStateException("Steward has no valid Good registration");
            InformationObservation.observe(out, intent.actorId(), InformationSubject.none(), InformationValue.player(context.random().choose(good).id()),
                InformationRecipientPolicy.ALIVE_ONLY, net.methanium.veiled.game.knowledge.information.domain.PublicInformationDomains.steward(intent.actorId()));
            return true;
        });
    }

    public static void registerKnight() {
        AbilityBuilders.startInfo("knight_info", DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, out) -> {
            var candidates = context.session().playersBySeat().stream().map(GamePlayer::id)
                .filter(id -> !id.equals(intent.actorId()))
                .filter(id -> context.registration().resolve(id).archetype() != RoleArchetype.INSTIGATOR).toList();
            if (candidates.size() < 2) throw new IllegalStateException("Knight has fewer than two valid players");
            InformationObservation.observe(out, intent.actorId(), InformationSubject.none(),
                InformationValue.players(context.random().shuffled(candidates).subList(0, 2)),
                InformationRecipientPolicy.ALIVE_ONLY, net.methanium.veiled.game.knowledge.information.domain.PublicInformationDomains.knight(intent.actorId()));
            return true;
        });
    }

    public static void registerNoble() {
        AbilityBuilders.startInfo("noble_info", DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, out) -> {
            List<UUID> good = new ArrayList<>();
            List<UUID> evil = new ArrayList<>();
            for (var player : context.session().playersBySeat()) {
                if (player.id().equals(intent.actorId())) continue;
                switch (context.registration().resolve(player.id()).team()) {
                    case GOOD -> good.add(player.id());
                    case BAD -> evil.add(player.id());
                }
            }
            if (evil.isEmpty() || good.size() < 2) throw new IllegalStateException("Noble has no valid three-player reading");
            List<UUID> result = new ArrayList<>(context.random().shuffled(good).subList(0, 2));
            result.add(context.random().choose(evil));
            InformationObservation.observe(out, intent.actorId(), InformationSubject.none(), InformationValue.players(context.random().shuffled(result)),
                InformationRecipientPolicy.ALIVE_ONLY, net.methanium.veiled.game.knowledge.information.domain.PublicInformationDomains.noble(intent.actorId()));
            return true;
        });
    }

    public static void registerShugenja() {
        AbilityBuilders.startInfo("shugenja_info", DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, out) -> {
            int seats = context.session().seats().clockwise().size();
            int clockwise = Integer.MAX_VALUE;
            int anticlockwise = Integer.MAX_VALUE;
            for (var player : context.session().playersBySeat()) {
                if (player.id().equals(intent.actorId()) || context.registration().resolve(player.id()).team() != Team.BAD) continue;
                int distance = context.session().seats().clockwiseDistance(intent.actorId(), player.id());
                clockwise = Math.min(clockwise, distance);
                anticlockwise = Math.min(anticlockwise, seats - distance);
            }
            if (clockwise == Integer.MAX_VALUE) throw new IllegalStateException("Shugenja has no Evil registration");
            boolean result = clockwise == anticlockwise ? context.random().chance(0.5) : clockwise < anticlockwise;
            var request = net.methanium.veiled.game.mechanics.action.effect.knowledge.ObservationRequest.modifiable(intent.actorId(), InformationSubject.none(),
                ObservationType.BOOLEAN_RESULT, InformationValue.yesNo(result), InformationRecipientPolicy.ALIVE_ONLY,
                net.methanium.veiled.game.knowledge.information.domain.PublicBooleanDomains.nearestEvilDirection(intent.actorId()));
            out.observe(request);
            return true;
        });
    }
}
