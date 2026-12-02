package net.methanium.veiled.game.content.core.abilities.information;

import net.methanium.veiled.game.content.core.abilities.policy.*;

import net.methanium.veiled.game.knowledge.information.delivery.*;
import net.methanium.veiled.game.knowledge.information.domain.*;
import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.session.state.*;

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

public final class NightRoleInformation {
    private NightRoleInformation() {}

    public static void registerSeamstress() {
        AbilityBuilders.nightAction("seamstress_info", TargetRules.exactlyLivingPlayers(2, false),
            TargetSpec.exactlyPlayers(2, TargetLifeRequirement.LIVING, false), AbilityAvailability.ALWAYS, 1,
            UseResetPolicy.NEVER, CoreActionPolicies.LOCKED_INFORMATION, DysfunctionPolicy.UNRELIABLE_INFORMATION,
            (context, intent, out) -> {
                var players = ((AbilityTarget.PlayerListTarget) intent.target()).players();
                boolean same = context.registration().resolve(players.get(0)).team() == context.registration().resolve(players.get(1)).team();
                var request = net.methanium.veiled.game.mechanics.action.effect.knowledge.ObservationRequest.modifiable(intent.actorId(), InformationSubject.players(players),
                    ObservationType.BOOLEAN_RESULT, InformationValue.yesNo(same), InformationRecipientPolicy.ALIVE_OR_DEAD,
                    net.methanium.veiled.game.knowledge.information.domain.PublicBooleanDomains.sameTeam(intent.actorId(), players.get(0), players.get(1)));
                out.observe(request);
                return true;
            });
    }

    public static void registerChambermaid() {
        AbilityBuilders.requiredNightAction("chambermaid_info", TargetRules.exactlyLivingPlayers(2, false),
            TargetSpec.exactlyPlayers(2, TargetLifeRequirement.LIVING, false), AbilityAvailability.ALWAYS, 1,
            UseResetPolicy.EACH_NIGHT, CoreActionPolicies.LOCKED_INFORMATION, DysfunctionPolicy.UNRELIABLE_INFORMATION,
            (context, intent, out) -> {
                var players = ((AbilityTarget.PlayerListTarget) intent.target()).players();
                int count = (int) players.stream().filter(player -> selectedActiveNightAbility(context.session(), player, context.selectedRound())).count();
                InformationObservation.observe(out, intent.actorId(), InformationSubject.players(players), InformationValue.integer(count),
                    InformationRecipientPolicy.ALIVE_OR_DEAD,
                    net.methanium.veiled.game.knowledge.information.domain.PublicNightActionDomains.chambermaid(intent.actorId(), players, context.selectedRound()));
                return true;
            });
    }

    public static void registerNightwatchman() {
        AbilityBuilders.nightAction("nightwatchman_info", TargetRules.OTHER_LIVING_PLAYER,
            TargetSpec.player(TargetLifeRequirement.LIVING, false), AbilityAvailability.ALWAYS, 1, UseResetPolicy.NEVER,
            CoreActionPolicies.LOCKED_INFORMATION, DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, out) -> {
                UUID recipient = ((AbilityTarget.PlayerTarget) intent.target()).playerId();
                InformationObservation.observe(out, recipient, InformationSubject.none(), InformationValue.player(intent.actorId()),
                    InformationRecipientPolicy.ALIVE_OR_DEAD,
                    net.methanium.veiled.game.knowledge.information.domain.PublicInformationDomains.possibleRoleHolder(
                        recipient, "nightwatchman", player -> !player.id().equals(recipient)));
                return true;
            });
    }

    private static boolean selectedActiveNightAbility(GameSession session, UUID player, int selectedRound) {
        return session.ledger().abilityDecisionsInRound(selectedRound).stream()
            .filter(record -> record.actor().equals(player) && record.kind() == AbilityDecisionRecord.DecisionKind.SELECTED)
            .anyMatch(record -> record.abilityId().equals("hydra_consensus")
                || session.content().ability(record.abilityId()).trigger() == AbilityTrigger.ACTIVE_NIGHT);
    }
}
