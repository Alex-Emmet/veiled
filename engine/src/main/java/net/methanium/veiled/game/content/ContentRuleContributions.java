package net.methanium.veiled.game.content;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import net.methanium.veiled.game.knowledge.information.registration.RegistrationBaseRule;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.action.eligibility.ActionCommitmentScope;
import net.methanium.veiled.game.mechanics.action.eligibility.ActionEligibilityRule;
import net.methanium.veiled.game.mechanics.action.mutation.ActionMutationPolicy;
import net.methanium.veiled.game.mechanics.action.mutation.ReplacementAdmissionRule;
import net.methanium.veiled.game.mechanics.death.life.ExecutionSubstitutionRule;
import net.methanium.veiled.game.mechanics.death.rules.DeathSettlementContribution;
import net.methanium.veiled.game.mechanics.meeting.VoteObservationRule;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.session.state.GameSession;

public record ContentRuleContributions(Map<String, RegistrationBaseRule> registrationBases,
        List<ActionEligibilityRule> actionEligibility, Function<GameSession, ActionCommitmentScope> actionCommitments,
        ActionMutationPolicy actionMutation, Map<String, ReplacementAdmissionRule> replacementAdmissions,
        Map<String, VoteObservationRule> voteObservations, Map<String, ExecutionSubstitutionRule> executionSubstitutions,
        List<DeathSettlementContribution> deathSettlement) {
    public static final ContentRuleContributions NONE = new ContentRuleContributions(Map.of());

    public ContentRuleContributions(Map<String, RegistrationBaseRule> registrationBases) {
        this(registrationBases, List.of(), session -> ActionCommitmentScope.NONE, ActionMutationPolicy.NONE,
            Map.of(), Map.of(), Map.of(), List.of());
    }

    public ContentRuleContributions {
        registrationBases = Map.copyOf(registrationBases);
        actionEligibility = List.copyOf(actionEligibility);
        Objects.requireNonNull(actionCommitments);
        Objects.requireNonNull(actionMutation);
        replacementAdmissions = Map.copyOf(replacementAdmissions);
        voteObservations = Map.copyOf(voteObservations);
        executionSubstitutions = Map.copyOf(executionSubstitutions);
        deathSettlement = List.copyOf(deathSettlement);
    }

    public RegistrationBaseRule registrationBase(String roleId) {
        return registrationBases.getOrDefault(roleId, RegistrationBaseRule.ACTUAL);
    }

    public boolean blocksAction(GameSession session, GamePlayer actor, AbilityInstance ability) {
        for (var rule : actionEligibility) {
            if (rule.blocks(session, actor, ability)) return true;
        }
        return false;
    }
}
