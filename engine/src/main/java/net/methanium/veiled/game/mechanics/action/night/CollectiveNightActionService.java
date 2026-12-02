package net.methanium.veiled.game.mechanics.action.night;

import net.methanium.veiled.game.history.output.CommittedHistoryBatch;

import net.methanium.veiled.game.session.state.*;


import net.methanium.veiled.game.mechanics.action.night.NightDecisionState;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpecValidator;
import net.methanium.veiled.game.content.core.roles.policies.HydraRules;
import net.methanium.veiled.game.history.action.AbilityDecisionRecord;
import net.methanium.veiled.game.history.action.NightTargetCommitmentRecord;
import net.methanium.veiled.game.session.error.GameRuleException;

public final class CollectiveNightActionService {
    public static final Set<net.methanium.veiled.game.knowledge.presentation.RuleConcept> HYDRA_CONCEPTS =
        Set.of(net.methanium.veiled.game.knowledge.presentation.RuleConcept.SHARED_TARGET_AGREEMENT);
    public static final TargetSpec HYDRA_TARGETS = TargetSpec.playerList(1, 2, true, true);

    public record CollectiveDecision(UUID instanceId, UUID participant, UUID source,
            AbilityTarget target, boolean forcedSkip) {}

    public record CollectiveDecisionView(UUID instanceId, AbilityTarget target,
            NightDecisionState state, boolean locked, boolean available) {}

    public record LockedHydraDecision(int round, UUID hydra, List<UUID> participants,
            Map<UUID, Set<UUID>> selections) {
        public LockedHydraDecision {
            participants = List.copyOf(participants);
            selections = selections.entrySet().stream().collect(Collectors.toUnmodifiableMap(
                Map.Entry::getKey, entry -> Set.copyOf(entry.getValue())));
        }

        public boolean unanimous() {
            if (participants.isEmpty() || selections.size() != participants.size()) return false;
            Set<UUID> first = selections.get(participants.getFirst());
            return first != null && participants.stream().map(selections::get).allMatch(first::equals);
        }

        public Set<UUID> hydraSelection() { return selections.getOrDefault(hydra, Set.of()); }
    }

    private final GameSession session;
    private final Map<UUID, CollectiveDecision> decisions = new LinkedHashMap<>();
    private LockedHydraDecision lockedHydra;
    private record Provenance(int roleGeneration, long lifeRevision, UUID sourceAbility,
            int sourceRoleGeneration, long sourceLifeRevision) {}
    private final Map<UUID, Provenance> provenance = new LinkedHashMap<>();
    private List<CollectiveDecision> frozen;
    private List<CollectiveDecision> admitted;

    private Provenance prepareProvenance(UUID participant, UUID source) {
        var player = session.player(participant);
        var holder = session.player(source);
        if (!HydraRules.isActiveHolder(session, source)) throw new GameRuleException("ABILITY_UNAVAILABLE");
        var capability = holder.abilities().stream().filter(value -> value.definition().id().equals("hydra_resolve"))
            .findFirst().orElseThrow(() -> new GameRuleException("ABILITY_UNAVAILABLE"));
        return new Provenance(player.roleGeneration(), player.lifeRevision(), capability.instanceId(),
            holder.roleGeneration(), holder.lifeRevision());
    }

    private void capture(UUID participant, UUID source) { provenance.put(participant, prepareProvenance(participant, source)); }

    public List<CollectiveDecision> adminSnapshot() { return List.copyOf(decisions.values()); }
    public NightDecisionState peekDecisionState(UUID participant, UUID instanceId) {
        var player = session.player(participant);
        var decision = decisions.get(instanceId);
        if (decision == null || !decision.participant().equals(participant) || !player.alive())
            return NightDecisionState.NOT_APPLICABLE;
        var original = provenance.get(participant);
        if (frozen == null && original != null && (original.roleGeneration() != player.roleGeneration()
                || original.lifeRevision() != player.lifeRevision())) return NightDecisionState.UNRESOLVED;
        return decision.target() != null ? NightDecisionState.SELECTED
            : decision.forcedSkip() ? NightDecisionState.PASSED : NightDecisionState.UNRESOLVED;
    }

    public net.methanium.veiled.game.participant.admin.AdminResult selectIfMissing(UUID owner, UUID id,
            AbilityTarget target, Runnable beforeCommit) {
        editable(owner, id);
        if (peekDecisionState(owner, id) != NightDecisionState.UNRESOLVED)
            return net.methanium.veiled.game.participant.admin.AdminResult.unchanged("already_answered");
        select(owner, id, target, beforeCommit);
        return net.methanium.veiled.game.participant.admin.AdminResult.applied("collective_selected");
    }

    public net.methanium.veiled.game.participant.admin.AdminResult forceSkipIfMissing(UUID owner, UUID id, Runnable beforeCommit) {
        var decision = editable(owner, id);
        if (peekDecisionState(owner, id) != NightDecisionState.UNRESOLVED)
            return net.methanium.veiled.game.participant.admin.AdminResult.unchanged("already_answered");
        var player = session.player(owner);
        var previous = provenance.get(owner);
        beforeCommit.run();
        if (previous != null && (previous.roleGeneration() != player.roleGeneration()
                || previous.lifeRevision() != player.lifeRevision())) provenance.remove(owner);
        decisions.put(id, new CollectiveDecision(id, owner, decision.source(), null, true));
        session.nightResponses().contentChanged(owner);
        return net.methanium.veiled.game.participant.admin.AdminResult.applied("collective_skipped");
    }

    public void freeze() { if (frozen == null) frozen = List.copyOf(decisions.values()); }
    public void admit() {
        freeze();
        admitted = frozen.stream().filter(value -> {
            var player = session.player(value.participant());
            var original = provenance.get(value.participant());
            var holder = session.player(value.source());
            return player.alive() && original != null && original.roleGeneration() == player.roleGeneration()
                && original.lifeRevision() == player.lifeRevision() && holder.alive()
                && original.sourceRoleGeneration() == holder.roleGeneration() && original.sourceLifeRevision() == holder.lifeRevision()
                && holder.abilities().stream().anyMatch(ability -> ability.instanceId().equals(original.sourceAbility()))
                && HydraRules.isActiveHolder(session, value.source());
        }).toList();
    }

    public CollectiveNightActionService(GameSession session) { this.session = session; }

    public void beginNight() {
        decisions.clear();
        provenance.clear();
        frozen = null;
        admitted = null;
        lockedHydra = null;
        if (session.round() == 0) return;
        HydraRules.activeLivingHolder(session).ifPresent(hydra -> {
            List<UUID> participants = java.util.stream.Stream.concat(java.util.stream.Stream.of(hydra.id()),
                HydraRules.livingAccomplices(session).stream().map(player -> player.id())).toList();
            for (UUID participant : participants) {
                String value = session.matchId().value() + ":" + session.round() + ":hydra_consensus:" + participant;
                UUID instance = UUID.nameUUIDFromBytes(value.getBytes(StandardCharsets.UTF_8));
                decisions.put(instance, new CollectiveDecision(instance, participant, hydra.id(), null, false));
                capture(participant, hydra.id());
            }
            session.audit("hydra_collective_open", hydra.id() + ":" + participants);
        });
    }

    public boolean handles(UUID instanceId) { return decisions.containsKey(instanceId); }

    private CollectiveDecision editable(UUID participant, UUID instanceId) {
        if (frozen != null) throw new GameRuleException("NIGHT_CHOICES_LOCKED");
        if (session.phase() != MatchPhase.NIGHT_SELECTION) throw new GameRuleException("NOT_NIGHT");
        CollectiveDecision decision = decisions.get(instanceId);
        if (decision == null || !decision.participant().equals(participant)) throw new GameRuleException("ABILITY_NOT_OWNED");
        if (!session.player(participant).alive()) throw new GameRuleException("ABILITY_LIFE_STATE_DISALLOWED");
        if (selectionLocked(participant)) throw new GameRuleException("NIGHT_CHOICES_LOCKED");
        return decision;
    }

    public void select(UUID participant, UUID instanceId, AbilityTarget target) {
        select(participant, instanceId, target,
            () -> session.adminDecisionProvenance().playerEdited(participant, instanceId));
    }

    private void select(UUID participant, UUID instanceId, AbilityTarget target, Runnable beforeCommit) {
        CollectiveDecision decision = editable(participant, instanceId);
        if (!TargetSpecValidator.valid(session, session.player(participant), HYDRA_TARGETS, target))
            throw new GameRuleException("INVALID_TARGET");
        var prepared = prepareProvenance(participant, decision.source());
        boolean changed = peekDecisionState(participant, instanceId) != NightDecisionState.SELECTED
            || !java.util.Objects.equals(decision.target(), target);
        beforeCommit.run();
        decisions.put(instanceId, new CollectiveDecision(instanceId, participant, decision.source(), target, false));
        provenance.put(participant, prepared);
        if (changed) session.nightResponses().contentChanged(participant);
        session.audit("hydra_collective_select", participant + ":" + instanceId + ":" + target);
    }

    public void clear(UUID participant, UUID instanceId) {
        CollectiveDecision decision = editable(participant, instanceId);
        session.adminDecisionProvenance().playerEdited(participant, instanceId);
        decisions.put(instanceId, new CollectiveDecision(instanceId, participant, decision.source(), null, false));
        if (decision.target() != null || decision.forcedSkip()) session.nightResponses().contentChanged(participant);
        session.audit("hydra_collective_clear", participant + ":" + instanceId);
    }

    public AbilityTarget selectedTarget(UUID participant, UUID instanceId) {
        CollectiveDecision decision = decisions.get(instanceId);
        return decision != null && decision.participant().equals(participant) ? decision.target() : null;
    }

    public NightDecisionState decisionState(UUID participant) {
        var player = session.player(participant);
        if (!player.alive()) return NightDecisionState.NOT_APPLICABLE;
        var original = provenance.get(participant);
        if (frozen == null && original != null && (original.roleGeneration() != player.roleGeneration()
                || original.lifeRevision() != player.lifeRevision())) {
            decisions.replaceAll((id, decision) -> decision.participant().equals(participant)
                ? new CollectiveDecision(id, participant, decision.source(), null, false) : decision);
            provenance.remove(participant);
        }
        return decisions.values().stream().filter(decision -> decision.participant().equals(participant))
            .map(decision -> decision.target() != null ? NightDecisionState.SELECTED
                : decision.forcedSkip() ? NightDecisionState.PASSED : NightDecisionState.UNRESOLVED)
            .findFirst().orElse(NightDecisionState.NOT_APPLICABLE);
    }

    public boolean nightComplete(UUID participant) { return !session.player(participant).alive() || decisionState(participant) != NightDecisionState.UNRESOLVED; }

    public boolean selectionLocked(UUID participant) {
        return frozen != null || lockedHydra != null || session.actions().nightSelectionLocked(participant);
    }

    public List<UUID> unresolvedRequiredIds(UUID participant) {
        return decisions.values().stream().filter(decision -> decision.participant().equals(participant))
            .filter(decision -> decision.target() == null && !decision.forcedSkip())
            .map(CollectiveDecision::instanceId).toList();
    }

    public List<CollectiveDecisionView> viewsFor(UUID participant) {
        if (session.phase() != MatchPhase.NIGHT_SELECTION && session.phase() != MatchPhase.NIGHT_RESOLUTION) return List.of();
        return decisions.values().stream().filter(decision -> decision.participant().equals(participant))
            .map(decision -> new CollectiveDecisionView(decision.instanceId(), decision.target(), decisionState(participant),
                selectionLocked(participant), session.phase() == MatchPhase.NIGHT_SELECTION && !selectionLocked(participant)))
            .toList();
    }

    public int forceResolveUnresolved() {
        return forceResolveUnresolved(null);
    }

    public int forceResolveUnresolved(UUID participant) {
        if (session.phase() != MatchPhase.NIGHT_SELECTION) throw new GameRuleException("NOT_NIGHT");
        if (lockedHydra != null && participant != null) return 0;
        if (lockedHydra != null) throw new GameRuleException("NIGHT_CHOICES_LOCKED");
        int forced = 0;
        for (var entry : decisions.entrySet()) {
            CollectiveDecision decision = entry.getValue();
            if (participant != null && !decision.participant().equals(participant)) continue;
            if (decisionState(decision.participant()) != NightDecisionState.UNRESOLVED) continue;
            entry.setValue(new CollectiveDecision(decision.instanceId(), decision.participant(), decision.source(), null, true));
            session.nightResponses().contentChanged(decision.participant());
            session.audit("hydra_collective_forced_skip", decision.participant() + ":" + decision.instanceId());
            forced++;
        }
        return forced;
    }

    public void lock() {
        if (lockedHydra != null || decisions.isEmpty()) return;
        if (decisions.values().stream().anyMatch(decision -> !nightComplete(decision.participant())))
            throw new IllegalStateException("Cannot lock unresolved collective decisions");
        Map<UUID, Set<UUID>> selections = new LinkedHashMap<>();
        if (admitted == null) admit();
        for (CollectiveDecision decision : admitted) {
            if (decision.target() instanceof AbilityTarget.PlayerListTarget target) {
                selections.put(decision.participant(), Set.copyOf(target.players()));
                if (session.journal() != null) session.journal().committed(CommittedHistoryBatch.single(new CommittedHistoryBatch.AbilityChoice(decision.participant(), "hydra_consensus", target)));
            }
            session.ledger().abilityDecision(session.factContext(), new AbilityDecisionRecord(decision.participant(),
                decision.instanceId(), "hydra_consensus", decision.forcedSkip()
                     ? AbilityDecisionRecord.DecisionKind.PASSED : AbilityDecisionRecord.DecisionKind.SELECTED, decision.target()));
            if (!decision.forcedSkip()) net.methanium.veiled.game.content.core.abilities.policy.GoonRecruitment.locked(session,
                decision.participant(), decision.instanceId(), "hydra_consensus",
                net.methanium.veiled.game.mechanics.ability.event.AbilityTrigger.ACTIVE_NIGHT, decision.target());
        }
        lockedHydra = new LockedHydraDecision(session.round(), decisions.values().iterator().next().source(),
            admitted.stream().map(CollectiveDecision::participant).toList(), selections);
        Set<UUID> targets = lockedHydra.hydraSelection();
        if (!targets.isEmpty()) {
            var hydra = session.player(lockedHydra.hydra());
            session.ledger().causalFact(session.factContext(), new NightTargetCommitmentRecord(
                session.round(), hydra.id(), "hydra_resolve", hydra.effectiveTeam(), targets.stream().sorted().toList()));
        }
        session.audit("hydra_collective_lock", lockedHydra.toString());
    }

    public Optional<LockedHydraDecision> lockedHydra() { return Optional.ofNullable(lockedHydra); }

    public void retireHolder(UUID holder) {
        decisions.entrySet().removeIf(entry -> entry.getValue().participant().equals(holder));
    }

    public void handoff(LockedHydraDecision before, UUID nextHolder, AbilityTarget target) {
        if (lockedHydra != before || before.round() != session.round()
                || !HydraRules.isActiveHolder(session, nextHolder)) throw new IllegalStateException("Stale Hydra handoff");
        var participants = before.participants().stream().map(id -> id.equals(before.hydra()) ? nextHolder : id).distinct().toList();
        var selections = new LinkedHashMap<>(before.selections());
        selections.remove(before.hydra());
        if (target instanceof AbilityTarget.PlayerListTarget list) selections.put(nextHolder, Set.copyOf(list.players()));
        lockedHydra = new LockedHydraDecision(session.round(), nextHolder, participants, selections);
        decisions.replaceAll((id, choice) -> new CollectiveDecision(id, choice.participant(), nextHolder, choice.target(), choice.forcedSkip()));
        var id = UUID.randomUUID();
        decisions.put(id, new CollectiveDecision(id, nextHolder, nextHolder, target, target == null));
        session.ledger().abilityDecision(session.factContext(), new AbilityDecisionRecord(nextHolder, id, "hydra_consensus",
            target == null ? AbilityDecisionRecord.DecisionKind.PASSED : AbilityDecisionRecord.DecisionKind.SELECTED, target));
        if (target != null) {
            net.methanium.veiled.game.content.core.abilities.policy.GoonRecruitment.locked(session, nextHolder, id, "hydra_consensus",
                net.methanium.veiled.game.mechanics.ability.event.AbilityTrigger.ACTIVE_NIGHT, target);
            session.ledger().causalFact(session.factContext(), new NightTargetCommitmentRecord(session.round(), nextHolder,
                "hydra_resolve", session.player(nextHolder).effectiveTeam(), target.explicitPlayers()));
        }
    }
}
