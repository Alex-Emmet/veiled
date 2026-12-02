package net.methanium.veiled.game.content.core.abilities.information;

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

final class InformationObservation {
    private InformationObservation() {}

    static void observe(ResolutionAccumulator out, UUID observer, InformationSubject subject,
            InformationValue value, InformationRecipientPolicy recipient, InformationDomain domain) {
        ObservationType type = switch (value.type()) {
            case BOOLEAN -> ObservationType.BOOLEAN_RESULT;
            case INTEGER -> ObservationType.COUNT_RESULT;
            default -> ObservationType.CUSTOM;
        };
        out.observe(ObservationRequest.modifiable(observer, subject, type, value, recipient, domain));
    }
}
