package net.methanium.veiled.game.content.core.roles.state;

import net.methanium.veiled.game.mechanics.death.model.*;

import net.methanium.veiled.game.knowledge.information.delivery.*;
import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.session.random.*;
import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.content.core.CoreStatuses;

import net.methanium.veiled.game.content.core.roles.policies.BorrowableAbilities;

import net.methanium.veiled.game.history.action.AbilityDecisionRecord;
import net.methanium.veiled.game.history.action.ActionExecutionId;
import net.methanium.veiled.game.history.economy.DailyIncomeTransferRecord;
import net.methanium.veiled.game.history.life.AttackReception;
import net.methanium.veiled.game.history.life.ExecutionRecord;
import net.methanium.veiled.game.history.meeting.VoteRecord;
import net.methanium.veiled.game.history.role.HistoricalIdentity;

import net.methanium.veiled.game.knowledge.information.delivery.Observation;

import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityNature;
import net.methanium.veiled.game.mechanics.ability.event.AbilityTrigger;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTargetValidator;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpecContext;

import net.methanium.veiled.game.mechanics.action.effect.life.LethalAttempt;
import net.methanium.veiled.game.mechanics.action.effect.life.LethalPolicy;
import net.methanium.veiled.game.mechanics.action.effect.role.PairedRoleTransformEffect;
import net.methanium.veiled.game.mechanics.action.effect.role.TeamChangeEffect;
import net.methanium.veiled.game.mechanics.action.effect.status.StatusApplication;
import net.methanium.veiled.game.mechanics.action.resolution.EffectProvenance;
import net.methanium.veiled.game.mechanics.action.resolution.ResolutionAccumulator;

import java.util.*;
import net.methanium.veiled.game.mechanics.action.*;
import net.methanium.veiled.game.mechanics.event.GameEvent;
import net.methanium.veiled.game.history.*;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.transition.*;
import net.methanium.veiled.game.content.role.setup.*;
import net.methanium.veiled.game.content.role.roster.model.*;
import net.methanium.veiled.game.content.role.roster.search.*;
import net.methanium.veiled.game.content.role.roster.calibration.*;
import net.methanium.veiled.game.mechanics.status.StatusLifetime;

/** Commitments belong to the match, not to replaceable role or ability instances. */
public final class SelectedRoleState {
    public record Redirect(UUID source, UUID from, UUID to, int dueRound) implements net.methanium.veiled.game.history.HistoryFact {}
    public record Redirected(UUID decisionId, UUID source, UUID from, UUID to, int round) implements net.methanium.veiled.game.history.HistoryFact {}
    public record LockedDecision(UUID decisionId, long lockedOrder, UUID actor, UUID ability, AbilityTarget originalTarget, int round) implements net.methanium.veiled.game.history.HistoryFact {}
    public record Suppression(UUID source, UUID target, int round) implements net.methanium.veiled.game.history.HistoryFact {}
    public record Collection(UUID source, UUID target, int selectedRound, int resolveRound, ActionExecutionId executionId) implements net.methanium.veiled.game.history.HistoryFact {}
    public record Guard(UUID source, UUID target, int round, int selectedRound, ActionExecutionId executionId) implements net.methanium.veiled.game.history.HistoryFact {}
    public record Patron(UUID heir, UUID patron) implements net.methanium.veiled.game.history.HistoryFact {}
    public record Retaliation(UUID source, String executionId, List<UUID> voters, int round, LethalAttempt.SourceRole role) implements net.methanium.veiled.game.history.HistoryFact {
        public Retaliation { voters = List.copyOf(voters); }
    }
    public record Borrow(UUID owner, String role, String ability, int round) implements net.methanium.veiled.game.history.HistoryFact {}
    public record AllegianceChanged(int round, UUID player, Team former, Team next, UUID source, String reason) implements net.methanium.veiled.game.history.HistoryFact {}
    public record PairedTransformation(PairedRoleTransformEffect effect) implements net.methanium.veiled.game.history.HistoryFact {}
    public record ObservationCopied(long deliveryId, UUID collector, UUID recipient) implements net.methanium.veiled.game.history.HistoryFact {}
    public record BoardVeto(UUID councillor, UUID target, long nominationId, HistoricalIdentity sourceIdentity,
            HistoricalIdentity targetIdentity) implements net.methanium.veiled.game.history.HistoryFact {
        public BoardVeto(UUID councillor, UUID target, long nominationId) { this(councillor, target, nominationId, null, null); }
    }
    public record OncePerMatchUse(UUID owner, String abilityId, UUID instance) implements net.methanium.veiled.game.history.HistoryFact {}
    public record RetaliationResolved(Retaliation commitment, UUID target) implements net.methanium.veiled.game.history.HistoryFact {}
    public record VigilantTriggered(Guard choice, UUID poisonedPlayer) implements net.methanium.veiled.game.history.HistoryFact {}
    private final GameSession session;
    private final ActionCommitments actions;
    private final ObservationCopyCommitments observationCopies;
    private final AttackReactionCommitments attackReactions;
    private final BorrowedAbilityGrants grants;
    private final Set<BoardVeto> consumedVetoes = new HashSet<>();

    public SelectedRoleState(GameSession session) {
        this.session = session;
        this.grants = new BorrowedAbilityGrants(session);
        this.observationCopies = new ObservationCopyCommitments(session);
        this.attackReactions = new AttackReactionCommitments(session);
        this.actions = new ActionCommitments(session);
    }

    public <T> List<T> facts(Class<T> type) {
        return session.ledger().factValues(type);
    }

    public boolean actual(UUID player, String role) {
        return session.player(player).role().definition().id().equals(role);
    }

    public void applyBorrow(Borrow grant) { grants.apply(grant); }

    public void applyVeto(BoardVeto veto) {
        if (consumedVetoes.add(veto)) session.meeting().veto(veto.target(), veto.nominationId());
    }

    public void expireGrants() { grants.expire(); }
    public boolean grantAvailable(AbilityInstance ability) { return grants.available(ability); }
    public boolean grantAvailable(AbilityInstance ability, int selectedRound) { return grants.available(ability, selectedRound); }
    public boolean borrowed(AbilityInstance ability) { return grants.borrowed(ability); }

    public void changeTeam(TeamChangeEffect effect) {
        var player = session.player(effect.target());
        Team previous = player.effectiveTeam();
        player.setTeamOverride(effect.team());
        if (previous == effect.team()) return;
        session.ledger().causalFact(session.factContext(), new AllegianceChanged(session.round(), player.id(), previous,
            effect.team(), effect.source(), effect.reason()));
        refreshIdentityKnowledge();
        session.views().publishAll();
    }

    public void transform(PairedRoleTransformEffect effect, List<GameEvent> events) {
        if (effect.cause().equals("snake_charmer")) {
            session.roleTransitions().snakeCharm(effect, events);
            return;
        }
        var first = session.player(effect.first());
        var second = session.player(effect.second());
        var firstRole = session.content().role(effect.firstRoleId());
        var secondRole = session.content().role(effect.secondRoleId());
        var appearance = session.content().role(effect.expectedSecondRole());
        java.util.stream.Stream.concat(firstRole.abilityIds().stream(), secondRole.abilityIds().stream()).forEach(session.content()::ability);
        if (first.id().equals(second.id()) || !first.alive() || !second.alive()
                || first.roleGeneration() != effect.firstGeneration() || second.roleGeneration() != effect.secondGeneration()
                || secondRole.id().equals("lunatic") && appearance.archetype() != RoleArchetype.INSTIGATOR
                || !actual(first.id(), effect.expectedFirstRole()) || !actual(second.id(), effect.expectedSecondRole())) {
            session.audit("stale_paired_transformation", effect.toString());
            return;
        }
        session.views().mutate(() -> {
            events.add(session.roles().transform(first.id(), firstRole));
            events.add(session.roles().transform(second.id(), secondRole, appearance));
        });
        session.ledger().causalFact(session.factContext(), new PairedTransformation(effect));
    }

    public void presentLunatic(GamePlayer player, String roleId) {
        var apparent = session.content().role(roleId);
        if (apparent.archetype() != RoleArchetype.INSTIGATOR) throw new IllegalArgumentException("Lunatic requires Instigator identity");
        player.role().setApparentDefinition(apparent);
        session.apparentRoles().install(player.id(), new net.methanium.veiled.game.content.role.apparent.ApparentRoleState());
        net.methanium.veiled.game.content.role.apparent.ApparentRoleProfiles.install(session, player, roleId);
        session.lunaticObservations().start(player);
    }

    public void refreshIdentityKnowledge() {
        session.lunaticObservations().refreshIdentities();
    }

    public void locked(GamePlayer actor, AbilityInstance ability, AbilityTarget target) {
        if (ability.definition().id().equals("registrar_info")) session.ledger().causalFact(session.factContext(),
            new OncePerMatchUse(actor.id(), ability.definition().id(), ability.instanceId()));
        if (ability.definition().trigger() == AbilityTrigger.ACTIVE_NIGHT) {
            UUID decisionId = UUID.nameUUIDFromBytes((session.matchId().value() + ":decision:" + session.round() + ":" + ability.instanceId())
                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
            session.ledger().causalFact(session.factContext(), new LockedDecision(decisionId, session.ledger().latestFactId() + 1,
                actor.id(), ability.instanceId(), target, session.round()));
        }
    }

    public boolean suppress(GamePlayer actor, AbilityInstance ability) { return actions.suppress(actor, ability); }
    public AbilityIntent rewrite(AbilityIntent intent, AbilityInstance ability, int selectedRound,
            net.methanium.veiled.game.mechanics.ability.target.TargetSpec selectionSpec) {
        return actions.rewrite(intent, ability, selectedRound, selectionSpec);
    }
    public void finishRewrite(UUID ability, boolean successful, ResolutionAccumulator output) {
        actions.finishRewrite(ability, successful, output);
    }

    public void copyObservation(Observation observation) { observationCopies.copy(observation); }

    public void reactToAttacks() { attackReactions.reactToAttacks(); }
    public List<LethalAttempt> takeRetaliations() { return attackReactions.takeRetaliations(); }
    public boolean hasPendingRetaliation() { return attackReactions.hasPendingRetaliation(); }

    public static List<UUID> yesVoters(GameSession session, ExecutionRecord execution) {
        var ballot = execution.origin().ballot();
        if (ballot == null) return List.of();
        return session.ledger().votesInRound(ballot.round()).stream()
            .filter(vote -> vote.nominationId() == ballot.nominationId()).filter(VoteRecord::effectiveYes)
            .map(VoteRecord::voter).distinct().toList();
    }

    public UUID incomeDestination(UUID payer, int day) {
        if (!actual(payer, "pariah") || session.statuses().hasFlag(session.player(payer),
                net.methanium.veiled.game.mechanics.status.StatusFlag.DUD_ABILITIES)) return payer;
        var others = session.playersBySeat().stream().filter(GamePlayer::alive).map(GamePlayer::id).filter(id -> !id.equals(payer)).toList();
        return others.isEmpty() ? payer : session.random(RandomDomain.ECONOMY).choose(others);
    }

    public void incomeTransferred(DailyIncomeTransferRecord fact) {
        session.ledger().causalFact(session.factContext(), fact);
        session.player(fact.payer()).knowledge().add(new KnowledgeEntry(ObservationType.COUNT_RESULT,
            InformationSubject.player(fact.recipient()), InformationValue.integer(fact.amount()), "pariah_income_sent", session.round(), session.phase()));
        session.player(fact.recipient()).knowledge().add(new KnowledgeEntry(ObservationType.COUNT_RESULT,
            InformationSubject.player(fact.payer()), InformationValue.integer(fact.amount()), "pariah_income_received", session.round(), session.phase()));
        session.views().publishAffected(Set.of(fact.payer(), fact.recipient()));
    }
}
