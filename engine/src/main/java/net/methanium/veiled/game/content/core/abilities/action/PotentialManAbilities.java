package net.methanium.veiled.game.content.core.abilities.action;

import net.methanium.veiled.game.history.semantics.PassiveEvidenceFact;
import net.methanium.veiled.game.content.core.abilities.policy.*;

import net.methanium.veiled.game.mechanics.death.model.*;

import net.methanium.veiled.game.knowledge.information.delivery.*;
import net.methanium.veiled.game.knowledge.information.domain.*;
import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.session.random.*;
import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.content.core.abilities.policy.AbilityBuilders;
import net.methanium.veiled.game.content.core.CoreStatuses;

import net.methanium.veiled.game.mechanics.ability.availability.AbilityAvailability;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent;
import net.methanium.veiled.game.mechanics.ability.event.AbilityTrigger;
import net.methanium.veiled.game.mechanics.ability.policy.DysfunctionPolicy;
import net.methanium.veiled.game.mechanics.ability.policy.ResolutionStep;
import net.methanium.veiled.game.mechanics.ability.policy.UseResetPolicy;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.ability.target.TargetRules;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;

import net.methanium.veiled.game.mechanics.action.effect.knowledge.ObservationRequest;
import net.methanium.veiled.game.mechanics.action.effect.life.LethalAttempt;
import net.methanium.veiled.game.mechanics.action.effect.life.LethalPolicy;
import net.methanium.veiled.game.mechanics.action.effect.status.StatusApplication;
import net.methanium.veiled.game.mechanics.action.resolution.ResolutionAccumulator;
import net.methanium.veiled.game.mechanics.action.resolution.ProducedLethalValidator;
import net.methanium.veiled.game.mechanics.action.resolution.ResolutionContext;

import java.util.List;
import java.util.UUID;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityEffect;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;

import net.methanium.veiled.game.mechanics.action.*;
import net.methanium.veiled.game.mechanics.death.model.AttackKind;
import net.methanium.veiled.game.history.action.AbilityDecisionRecord;

public final class PotentialManAbilities {
    private PotentialManAbilities() {}

    public static void initialize() {
        AbilityBuilders.requiredNightAction("potential_man_attempt", TargetRules.LIVING_PLAYER, TargetSpec.player(true, true),
            AbilityAvailability.ALWAYS, 1, UseResetPolicy.EACH_NIGHT, ResolutionStep.PROTECTION_AND_LETHAL,
            (context, intent, out) -> {
                var target = ((AbilityTarget.PlayerTarget) intent.target()).playerId();
                int roll = context.session().random(net.methanium.veiled.game.session.random.RandomDomain.NIGHT_RESOLUTION).betweenInclusive(0, 8);
                out.causalFact(new PotentialAttempt(intent.actorId(), target, roll, context.session().round()));
                if (roll < 3) out.status(new StatusApplication(intent.actorId(), target, CoreStatuses.POISONED, 1,
                    new net.methanium.veiled.game.mechanics.status.StatusLifetime.EndOfDay(context.session().round() + 1)));
                else if (roll == 3) out.lethal(new LethalAttempt(intent.actorId(), target, "potential_man_attempt", AttackKind.ABILITY_KILL, LethalPolicy.UNSTOPPABLE));
                else if (roll < 6) out.lethal(new LethalAttempt(intent.actorId(), target, "potential_man_attempt", AttackKind.DEMON_NIGHT_KILL, LethalPolicy.NORMAL));
                return true;
            });
        // Draws happen once when evaluation begins; the borrowed effect then resumes without replaying them.
        AbilityBuilders.nightlyInfo("potential_man_info", AbilityAvailability.ALWAYS, DysfunctionPolicy.UNRELIABLE_INFORMATION,
            (AbilityEffect.Resumable) (context, intent, out) -> {
                var actions = publicActions(context.session());
                var targeted = context.session().ledger().abilityDecisionsInRound(context.selectedRound()).stream()
                    .filter(record -> record.kind() == AbilityDecisionRecord.DecisionKind.SELECTED && record.trigger() == AbilityTrigger.ACTIVE_NIGHT)
                    .filter(record -> record.target().explicitPlayers().contains(intent.actorId()))
                    .map(AbilityDecisionRecord::abilityId).sorted().toList();
                String actual = targeted.isEmpty() ? "none" : context.session().random().choose(targeted);
                var alternatives = actions.stream().filter(id -> !id.equals(actual)).toList();
                int retention = context.session().matchParameters().roleRules().get(
                    net.methanium.veiled.config.role.CoreRoleRuleSettings.POTENTIAL_ACTUAL_ACTION_DENOMINATOR);
                String reported = context.session().random().betweenInclusive(1, retention) == 1 || alternatives.isEmpty()
                    ? actual : context.session().random().choose(alternatives);
                int accuracy = context.session().matchParameters().roleRules().get(
                    net.methanium.veiled.config.role.CoreRoleRuleSettings.POTENTIAL_ACCURACY_DENOMINATOR);
                boolean accurate = context.session().random().betweenInclusive(1, accuracy) == 1;
                var actor = context.player(intent.actorId());
                var boundary = ActionMutationCatalogue.SearchBoundary.capture(context.session(), actor, context.ability());
                var report = new Report(actions, actual, reported, accurate);
                return ActionMutationCatalogue.beginCandidates(context.session(), actor, context.ability(),
                    context.selectedRound(), true, boundary).then(candidates -> {
                        if (candidates == null || !boundary.current(context.session(), actor)) return ExactWork.completed(false);
                        var borrowed = candidates.stream().filter(candidate -> candidate.ability().definition().id().equals(reported))
                            .findFirst().orElse(null);
                        if (borrowed == null) return finishBorrowed(context, out, actor.id(), report, null);

                        return ActionMutationCatalogue.beginStillLegal(context.session(), actor, borrowed).then(valid -> {
                            if (!valid || !boundary.current(context.session(), actor)
                                    || !ActionMutationCatalogue.stillPermitted(context.session(), actor, borrowed))
                                return ExactWork.completed(false);
                            return finishBorrowed(context, out, actor.id(), report, borrowed);
                        });
                    });
            });
    }

    private record Report(List<String> actions, String actual, String reported, boolean accurate) {}

    private static ExactWork<Boolean> finishBorrowed(ResolutionContext context, ResolutionAccumulator out, UUID recipient,
            Report report, ActionMutationCatalogue.Mutation borrowed) {
        var session = context.session();
        String actual = report.actual();
        String reported = report.reported();
        boolean accurate = report.accurate();
        var information = new ResolutionAccumulator();
        var borrowedContext = borrowed == null ? null : context.borrowedReading(borrowed.ability(), borrowed.event(),
            recipient, !accurate || context.unreliableInformation());
        var borrowedWork = borrowed == null ? ExactWork.completed(false) : borrowed.ability().definition().effect().begin(borrowedContext,
            new AbilityIntent(recipient, borrowed.ability().instanceId(), borrowed.target()), information);
        return borrowedWork.map(resolved -> {
            ObservationRequest reading = null;
            if (resolved) ProducedLethalValidator.validate(session.content(), borrowed.ability().definition(), information);
            if (resolved && !information.observations().isEmpty()) {
                reading = session.random().choose(information.observations());
                out.registrationTrace(borrowedContext.registration().trace());
            }
            var values = new java.util.LinkedHashSet<String>(report.actions());
            values.add(actual);
            values.add("none");
            InformationValue truth;
            InformationDomain domain;
            if (reading == null) {
                truth = packet(recipient, reported, ObservationType.CUSTOM, InformationSubject.none(), InformationValue.text(reported));
                domain = InformationDomains.values(values.stream().map(id -> packet(recipient, id, ObservationType.CUSTOM,
                    InformationSubject.none(), InformationValue.text(id))).toList());
            } else {
                var chosen = reading;
                truth = packet(recipient, reported, chosen.type(), chosen.subject(), chosen.mechanicalValue());
                domain = new InformationDomain() {
                    @Override
                    public List<InformationValue> candidates(GameSession session,
                            ObservationRequest request) {
                        if (request == null) return chosen.domain().validatedCandidates(session, chosen).stream()
                            .map(value -> packet(recipient, reported, chosen.type(), chosen.subject(), value)).toList();
                        return prepare(session, request, null).values();
                    }

                    @Override
                    public net.methanium.veiled.game.mechanics.resolution.ExactWork<PreparedInformationDomain> beginPreparation(
                            GameSession session, ObservationRequest request,
                            PreparedInformationDomain previous) {
                        return chosen.domain().beginPreparation(session, chosen, previous == null ? null : previous.packetInner())
                            .then(inner -> inner.beginPacketProjection(request, truth.receivedInformation(), previous));
                    }

                    @Override
                    public PreparedInformationDomain prepare(GameSession session,
                            ObservationRequest request, PreparedInformationDomain previous) {
                        return beginPreparation(session, request, previous).finishBlocking();
                    }
                };
            }
            var request = ObservationRequest.modifiable(recipient, InformationSubject.none(), ObservationType.CUSTOM,
                truth, InformationRecipientPolicy.ALIVE_ONLY, domain);
            if (reading != null) request = request.withValidity(reading.validity());
            out.causalFact(new PotentialInformation(actual, reported, accurate));
            out.observe(accurate && (reading == null || !reading.forceUnreliable()) ? request : request.forcedUnreliable());
            return true;
        });
    }


    private static InformationValue packet(java.util.UUID recipient, String action, ObservationType type,
            InformationSubject subject, InformationValue value) {
        return InformationValue.receivedInformation(new ReceivedInformationValue(recipient, type, subject, value, action));
    }

    static List<String> publicActions(net.methanium.veiled.game.session.state.GameSession session) {
        return session.possibleRoleIds().stream().map(session.content()::role).flatMap(role -> role.abilityIds().stream())
            .distinct().filter(id -> {
                var ability = session.content().ability(id);
                return ability.trigger() == AbilityTrigger.ACTIVE_NIGHT || ability.trigger() == AbilityTrigger.ACTIVE_DAY
                    || ability.trigger() == AbilityTrigger.EACH_NIGHT;
            }).sorted().toList();
    }
    record PotentialAttempt(java.util.UUID actor, java.util.UUID target, int roll, int round) implements PassiveEvidenceFact {}
    record PotentialInformation(String actualAction, String selectedAction, boolean accurateRoll) implements PassiveEvidenceFact {}
}
