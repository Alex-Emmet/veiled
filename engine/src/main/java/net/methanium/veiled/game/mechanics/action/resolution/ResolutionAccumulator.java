package net.methanium.veiled.game.mechanics.action.resolution;

import net.methanium.veiled.game.history.HistoryFact;
import net.methanium.veiled.game.history.semantics.PassiveEvidenceFact;
import net.methanium.veiled.game.history.semantics.RuleCommitmentFact;
import net.methanium.veiled.game.knowledge.information.publicmodel.LethalDeclaration.Production;
import net.methanium.veiled.game.knowledge.information.delivery.*;

import net.methanium.veiled.game.mechanics.action.effect.knowledge.KnowledgeGrant;
import net.methanium.veiled.game.mechanics.action.effect.knowledge.ObservationRequest;
import net.methanium.veiled.game.mechanics.action.effect.knowledge.PlayerNoticeEffect;
import net.methanium.veiled.game.mechanics.action.effect.knowledge.PublicNoticeEffect;
import net.methanium.veiled.game.mechanics.action.effect.life.ExecutionEffect;
import net.methanium.veiled.game.mechanics.action.effect.life.ExecutionPardonCommitment;
import net.methanium.veiled.game.mechanics.action.effect.life.ExecutionRegistrationWinCommitment;
import net.methanium.veiled.game.mechanics.action.effect.life.ExecutionWinCommitment;
import net.methanium.veiled.game.mechanics.action.effect.life.LethalAttempt;
import net.methanium.veiled.game.mechanics.action.effect.life.LethalRedirectEffect;
import net.methanium.veiled.game.mechanics.action.effect.life.ProtectionEffect;
import net.methanium.veiled.game.mechanics.action.effect.life.ReviveEffect;
import net.methanium.veiled.game.mechanics.action.effect.life.ScheduledLethalCommitment;
import net.methanium.veiled.game.mechanics.action.effect.memory.AbilityMemoryEffect;
import net.methanium.veiled.game.mechanics.action.effect.memory.MatchMemoryEffect;
import net.methanium.veiled.game.mechanics.action.effect.memory.RoleMemoryEffect;
import net.methanium.veiled.game.mechanics.action.effect.memory.RoleMemoryRemoveEffect;
import net.methanium.veiled.game.mechanics.action.effect.memory.RoleMemorySetEffect;
import net.methanium.veiled.game.mechanics.action.effect.role.PairedRoleTransformEffect;
import net.methanium.veiled.game.mechanics.action.effect.role.RoleTransformEffect;
import net.methanium.veiled.game.mechanics.action.effect.role.TeamChangeEffect;
import net.methanium.veiled.game.mechanics.action.effect.status.StatusApplication;
import net.methanium.veiled.game.mechanics.action.effect.status.StatusRemoval;

import net.methanium.veiled.game.session.state.GameSession;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import net.methanium.veiled.game.history.action.TerminalInformationProjectionRecord.OmittedOutput;
import net.methanium.veiled.game.knowledge.information.delivery.InformationUnreliabilityCause;
import net.methanium.veiled.game.knowledge.information.registration.RegistrationResolution;

public final class ResolutionAccumulator {
    private final java.util.List<Long> committedFactIds = new java.util.ArrayList<>();
    public java.util.List<Long> committedFactIds() { return java.util.List.copyOf(committedFactIds); }
    void committedFact(long id) { committedFactIds.add(id); }
    private EvaluationMode evaluationMode = EvaluationMode.GAMEPLAY;
    void evaluatedIn(EvaluationMode mode) { evaluationMode = mode; }
    EvaluationMode evaluationMode() { return evaluationMode; }

    private boolean invalidated;
    private boolean applied;
    void invalidate() { invalidated = true; }
    boolean invalidated() { return invalidated; }
    void applied() { applied = true; }
    boolean wasApplied() { return applied; }
    private boolean forceUnreliableInformation;
    private List<RegistrationResolution> registrationTrace = List.of();
    private Set<InformationUnreliabilityCause> unreliabilityCauses = Set.of();
    private final List<LethalAttempt>
        lethalAttempts = new ArrayList<>();

    private final List<ProtectionEffect>
        protections = new ArrayList<>();
    private final List<LethalRedirectEffect> lethalRedirects = new ArrayList<>();

    private final List<ObservationRequest>
        observations = new ArrayList<>();

    private final List<StatusApplication>
        statusApplications = new ArrayList<>();
    private final Set<StatusApplication> appliedStatuses = new java.util.HashSet<>();
    void statusApplied(StatusApplication status) { appliedStatuses.add(status); }
    boolean wasStatusApplied(StatusApplication status) { return appliedStatuses.contains(status); }

    private final List<KnowledgeGrant>
        knowledgeGrants = new ArrayList<>();
    private final List<ExecutionEffect> executions = new ArrayList<>();
    private final List<RoleTransformEffect> transformations = new ArrayList<>();
    private final List<TeamChangeEffect> teamChanges = new ArrayList<>();
    private final List<PairedRoleTransformEffect> pairedTransforms = new ArrayList<>();
    public void changeTeam(TeamChangeEffect effect) { teamChanges.add(effect); }
    public List<TeamChangeEffect> teamChanges() { return List.copyOf(teamChanges); }
    public void pairedTransform(PairedRoleTransformEffect effect) { pairedTransforms.add(effect); }
    public List<PairedRoleTransformEffect> pairedTransforms() { return List.copyOf(pairedTransforms); }
    private final List<ScheduledLethalCommitment> scheduledLethals = new ArrayList<>();
    private final List<ExecutionWinCommitment> executionWins = new ArrayList<>();
    private final List<ExecutionRegistrationWinCommitment> executionRegistrationWins = new ArrayList<>();
    private final List<ExecutionPardonCommitment> executionPardons = new ArrayList<>();
    private final List<ReviveEffect> revivals = new ArrayList<>();
    private final List<StatusRemoval> statusRemovals = new ArrayList<>();
    private final List<RoleMemoryEffect> roleMemoryEffects = new ArrayList<>();
    private final List<RoleMemorySetEffect> roleMemorySets = new ArrayList<>();
    private final List<RoleMemoryRemoveEffect> roleMemoryRemovals = new ArrayList<>();
    private final List<MatchMemoryEffect<?>> matchMemoryEffects = new ArrayList<>();
    private final List<AbilityMemoryEffect> abilityMemoryEffects = new ArrayList<>();
    private final List<NominationPlacementEffect> nominationPlacementEffects = new ArrayList<>();
    private final List<net.methanium.veiled.game.mechanics.ability.availability.AbilitySuppression> suppressions = new ArrayList<>();
    private final List<PlayerNoticeEffect> notices = new ArrayList<>();
    private final List<PublicNoticeEffect> publicNotices = new ArrayList<>();
    private final List<CommitmentEmission> commitments = new ArrayList<>();
    private final List<java.util.UUID> explicitTargets = new ArrayList<>();

    public void explicitTarget(java.util.UUID playerId) {
        java.util.Objects.requireNonNull(playerId);
        if (!explicitTargets.contains(playerId)) explicitTargets.add(playerId);
    }

    public List<java.util.UUID> explicitTargets() { return List.copyOf(explicitTargets); }

    public void causalFact(HistoryFact fact) {
        java.util.Objects.requireNonNull(fact);
        if (fact instanceof PassiveEvidenceFact evidence) {
            if (fact instanceof RuleCommitmentFact) throw new IllegalArgumentException("Fact has conflicting semantic classifications");
            commitments.add(new CommitmentEmission.Evidence(evidence));
        } else if (fact instanceof RuleCommitmentFact rule) {
            commitments.add(new CommitmentEmission.Rule(rule));
        } else {
            commitments.add(new CommitmentEmission.Unclassified(fact));
        }
    }
    public void borrow(net.methanium.veiled.game.mechanics.action.effect.role.BorrowAbilityEffect effect) {
        commitments.add(new CommitmentEmission.Borrow(java.util.Objects.requireNonNull(effect)));
    }
    public void veto(net.methanium.veiled.game.mechanics.action.effect.meeting.BoardVetoEffect effect) {
        commitments.add(new CommitmentEmission.Veto(java.util.Objects.requireNonNull(effect)));
    }
    List<CommitmentEmission> commitmentEmissions() { return java.util.Collections.unmodifiableList(commitments); }
    public List<HistoryFact> causalFacts() {
        return commitments.stream().filter(CommitmentEmission.Fact.class::isInstance)
            .map(CommitmentEmission.Fact.class::cast).map(CommitmentEmission.Fact::value).toList();
    }
    private boolean hasMechanicalCommitment() {
        return commitments.stream().anyMatch(emission -> !(emission instanceof CommitmentEmission.Evidence));
    }

    boolean hasUnclassifiedFact() {
        return commitments.stream().anyMatch(CommitmentEmission.Unclassified.class::isInstance);
    }

    Set<Production> producedLethals() {
        var produced = java.util.EnumSet.noneOf(Production.class);
        if (!lethalAttempts.isEmpty()) produced.add(Production.DIRECT);
        if (!scheduledLethals.isEmpty()) produced.add(Production.SCHEDULED);
        if (!executions.isEmpty()) produced.add(Production.EXECUTION);
        for (var emission : commitments) {
            if (emission instanceof CommitmentEmission.Rule rule) produced.addAll(rule.value().lethalProductions());
        }
        produced.remove(Production.NONE);
        return produced;
    }

    public void suppress(net.methanium.veiled.game.mechanics.ability.availability.AbilitySuppression suppression) { suppressions.add(suppression); }
    public void notice(PlayerNoticeEffect notice) { notices.add(notice); }
    public List<net.methanium.veiled.game.mechanics.ability.availability.AbilitySuppression> suppressions() { return List.copyOf(suppressions); }
    public List<PlayerNoticeEffect> notices() { return List.copyOf(notices); }
    public void publicNotice(PublicNoticeEffect notice) { publicNotices.add(notice); }
    public List<PublicNoticeEffect> publicNotices() { return List.copyOf(publicNotices); }

    public void lethal(
        LethalAttempt attempt
    ) {
        lethalAttempts.add(attempt);
    }

    public void captureSourceRole(java.util.UUID source, LethalAttempt.SourceRole role) {
        lethalAttempts.replaceAll(attempt -> attempt.source().equals(source) && attempt.sourceRole() == null
            ? attempt.withSourceRole(role) : attempt);
    }

    public void protect(
        ProtectionEffect effect
    ) {
        protections.add(effect);
    }

    public void redirectLethal(LethalRedirectEffect effect) { lethalRedirects.add(effect); }
    public List<LethalRedirectEffect> lethalRedirects() { return List.copyOf(lethalRedirects); }

    public void observe(
        ObservationRequest request
    ) {
        observations.add(request);
    }

    public void status(StatusApplication application) {
        statusApplications.add(application);
    }

    public void knowledge(KnowledgeGrant grant) {
        knowledgeGrants.add(grant);
    }

    public void execution(ExecutionEffect effect) { executions.add(effect); }
    public void transform(RoleTransformEffect effect) { transformations.add(effect); }
    public void scheduleLethal(ScheduledLethalCommitment effect) { scheduledLethals.add(effect); }
    public void executionWin(ExecutionWinCommitment effect) { executionWins.add(effect); }
    public void executionRegistrationWin(ExecutionRegistrationWinCommitment effect) { executionRegistrationWins.add(effect); }
    public void executionPardon(ExecutionPardonCommitment effect) { executionPardons.add(effect); }
    public void revive(ReviveEffect effect) { revivals.add(effect); }
    public void removeStatus(StatusRemoval removal) { statusRemovals.add(removal); }
    public void roleMemory(RoleMemoryEffect effect) { roleMemoryEffects.add(effect); }
    public void setRoleMemory(RoleMemorySetEffect effect) { roleMemorySets.add(effect); }
    public void removeRoleMemory(RoleMemoryRemoveEffect effect) { roleMemoryRemovals.add(effect); }
    public void matchMemory(MatchMemoryEffect<?> effect) { matchMemoryEffects.add(effect); }
    public List<MatchMemoryEffect<?>> matchMemoryEffects() { return List.copyOf(matchMemoryEffects); }
    public void abilityMemory(AbilityMemoryEffect effect) { abilityMemoryEffects.add(effect); }
    public void nominationPlacement(NominationPlacementEffect effect) { nominationPlacementEffects.add(effect); }
    public void forceUnreliableInformation() {
        forceUnreliableInformation = true;
        unreliabilityCauses = Set.of(InformationUnreliabilityCause.FORCED);
    }
    public void forceUnreliableInformation(Set<InformationUnreliabilityCause> causes) {
        forceUnreliableInformation = true;
        unreliabilityCauses = Set.copyOf(causes);
    }
    public void registrationTrace(List<RegistrationResolution> trace) { registrationTrace = List.copyOf(trace); }
    public List<RegistrationResolution> registrationTrace() { return registrationTrace; }
    public Set<InformationUnreliabilityCause> unreliabilityCauses() { return unreliabilityCauses; }
    public boolean unreliableInformationForced() { return forceUnreliableInformation; }
    public boolean hasWorldEffects() {
        return hasMechanicalCommitment() || !teamChanges.isEmpty() || !pairedTransforms.isEmpty() || !lethalAttempts.isEmpty() || !protections.isEmpty() || !statusApplications.isEmpty()
            || !lethalRedirects.isEmpty() || !knowledgeGrants.isEmpty() || !executions.isEmpty() || !transformations.isEmpty()
            || !revivals.isEmpty() || !statusRemovals.isEmpty() || !nominationPlacementEffects.isEmpty()
            || !suppressions.isEmpty() || !notices.isEmpty() || !scheduledLethals.isEmpty()
            || !executionWins.isEmpty() || !executionRegistrationWins.isEmpty() || !executionPardons.isEmpty() || !publicNotices.isEmpty()
            || !matchMemoryEffects.isEmpty();
    }

    public boolean hasUnsafeMechanicalEffects() { return hasWorldEffects(); }

    Set<OmittedOutput> terminalOmissions() {
        var omitted = java.util.EnumSet.noneOf(OmittedOutput.class);
        if (!lethalAttempts.isEmpty()) omitted.add(OmittedOutput.LETHAL_ATTEMPTS);
        if (!protections.isEmpty()) omitted.add(OmittedOutput.PROTECTIONS);
        if (!lethalRedirects.isEmpty()) omitted.add(OmittedOutput.LETHAL_REDIRECTS);
        if (!statusApplications.isEmpty() || !statusRemovals.isEmpty()) omitted.add(OmittedOutput.STATUSES);
        if (!executions.isEmpty()) omitted.add(OmittedOutput.EXECUTIONS);
        if (!scheduledLethals.isEmpty() || !executionWins.isEmpty() || !executionRegistrationWins.isEmpty()
                || !executionPardons.isEmpty()) {
            omitted.add(OmittedOutput.RULE_COMMITMENTS);
        }
        if (!transformations.isEmpty() || !pairedTransforms.isEmpty()) omitted.add(OmittedOutput.ROLE_TRANSFORMS);
        if (!teamChanges.isEmpty()) omitted.add(OmittedOutput.TEAM_CHANGES);
        if (!revivals.isEmpty()) omitted.add(OmittedOutput.REVIVALS);
        if (!roleMemoryEffects.isEmpty() || !roleMemorySets.isEmpty() || !roleMemoryRemovals.isEmpty()) omitted.add(OmittedOutput.ROLE_MEMORY);
        if (!abilityMemoryEffects.isEmpty()) omitted.add(OmittedOutput.ABILITY_MEMORY);
        if (!matchMemoryEffects.isEmpty()) omitted.add(OmittedOutput.MATCH_MEMORY);
        if (!nominationPlacementEffects.isEmpty()) omitted.add(OmittedOutput.NOMINATION_PLACEMENTS);
        if (!suppressions.isEmpty()) omitted.add(OmittedOutput.SUPPRESSIONS);
        if (!knowledgeGrants.isEmpty()) omitted.add(OmittedOutput.KNOWLEDGE_GRANTS);
        if (!notices.isEmpty()) omitted.add(OmittedOutput.PLAYER_NOTICES);
        if (!publicNotices.isEmpty()) omitted.add(OmittedOutput.PUBLIC_NOTICES);
        return omitted;
    }

    /** Everything except private failure feedback and resolution provenance. */
    public boolean hasGameplayEffects() {
        return hasMechanicalCommitment() || !teamChanges.isEmpty() || !pairedTransforms.isEmpty() || !lethalAttempts.isEmpty() || !protections.isEmpty() || !lethalRedirects.isEmpty()
            || !observations.isEmpty() || !statusApplications.isEmpty() || !knowledgeGrants.isEmpty()
            || !executions.isEmpty() || !transformations.isEmpty() || !scheduledLethals.isEmpty()
            || !executionWins.isEmpty() || !executionRegistrationWins.isEmpty() || !executionPardons.isEmpty()
            || !revivals.isEmpty() || !statusRemovals.isEmpty() || !roleMemoryEffects.isEmpty()
            || !roleMemorySets.isEmpty() || !roleMemoryRemovals.isEmpty() || !matchMemoryEffects.isEmpty()
            || !abilityMemoryEffects.isEmpty() || !nominationPlacementEffects.isEmpty()
            || !suppressions.isEmpty() || !publicNotices.isEmpty() || !commitments.isEmpty() || !explicitTargets.isEmpty();
    }

    /** Memory may affect public rules or another player's available choices. Invalidate conservatively. */
    public boolean hasSharedViewEffects() {
        return hasMechanicalCommitment() || !teamChanges.isEmpty() || !pairedTransforms.isEmpty() || !lethalAttempts.isEmpty() || !protections.isEmpty() || !lethalRedirects.isEmpty()
            || !statusApplications.isEmpty() || !statusRemovals.isEmpty() || !executions.isEmpty()
            || !transformations.isEmpty() || !revivals.isEmpty() || !suppressions.isEmpty()
            || !nominationPlacementEffects.isEmpty() || !scheduledLethals.isEmpty() || !executionWins.isEmpty()
            || !executionRegistrationWins.isEmpty() || !executionPardons.isEmpty() || !roleMemoryEffects.isEmpty()
            || !roleMemorySets.isEmpty() || !roleMemoryRemovals.isEmpty() || !matchMemoryEffects.isEmpty()
            || !abilityMemoryEffects.isEmpty() || !publicNotices.isEmpty();
    }

    public boolean hasNonObservationEffects() { return hasWorldEffects(); }

    public void merge(ResolutionAccumulator other) {
        teamChanges.addAll(other.teamChanges);
        pairedTransforms.addAll(other.pairedTransforms);
        lethalAttempts.addAll(other.lethalAttempts);
        protections.addAll(other.protections);
        lethalRedirects.addAll(other.lethalRedirects);
        observations.addAll(other.observations);
        statusApplications.addAll(other.statusApplications);
        knowledgeGrants.addAll(other.knowledgeGrants);
        executions.addAll(other.executions);
        transformations.addAll(other.transformations);
        scheduledLethals.addAll(other.scheduledLethals);
        executionWins.addAll(other.executionWins);
        executionRegistrationWins.addAll(other.executionRegistrationWins);
        executionPardons.addAll(other.executionPardons);
        revivals.addAll(other.revivals);
        statusRemovals.addAll(other.statusRemovals);
        roleMemoryEffects.addAll(other.roleMemoryEffects);
        roleMemorySets.addAll(other.roleMemorySets);
        roleMemoryRemovals.addAll(other.roleMemoryRemovals);
        matchMemoryEffects.addAll(other.matchMemoryEffects);
        abilityMemoryEffects.addAll(other.abilityMemoryEffects);
        nominationPlacementEffects.addAll(other.nominationPlacementEffects);
        suppressions.addAll(other.suppressions);
        notices.addAll(other.notices);
        publicNotices.addAll(other.publicNotices);
        commitments.addAll(other.commitments);
        other.explicitTargets.forEach(this::explicitTarget);
        forceUnreliableInformation |= other.forceUnreliableInformation;
        registrationTrace = java.util.stream.Stream.concat(registrationTrace.stream(), other.registrationTrace.stream()).toList();
        unreliabilityCauses = java.util.stream.Stream.concat(unreliabilityCauses.stream(), other.unreliabilityCauses.stream()).collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    public List<LethalAttempt>
    lethalAttempts() {
        return List.copyOf(lethalAttempts);
    }

    public List<ProtectionEffect>
    protections() {
        return List.copyOf(protections);
    }

    public List<ObservationRequest>
    observations() {
        return List.copyOf(observations);
    }

    List<ObservationRequest> observationsForDelivery() {
        return java.util.Collections.unmodifiableList(observations);
    }

    public void prepareObservationDomains(GameSession session) {
        beginObservationDomains(session).finishBlocking();
    }

    net.methanium.veiled.game.mechanics.resolution.ExactWork<Void> beginObservationDomains(GameSession session) {
        return new net.methanium.veiled.game.mechanics.resolution.ExactWork<>() {
            private int index;
            private boolean prepared;
            private net.methanium.veiled.game.mechanics.resolution.ExactWork<
                net.methanium.veiled.game.knowledge.information.domain.PreparedInformationDomain> pending;

            public boolean advance(net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget budget) {
                while (index < observations.size()) {
                    var request = observations.get(index);
                    if (pending == null) {
                        if (!budget.trySpend()) return false;
                        if (request.modificationPolicy() != InformationModificationPolicy.MODIFIABLE) {
                            index++;
                            continue;
                        }
                        pending = request.domain().beginPreparation(session, request, request.preparedDomain());
                    }
                    if (!prepared) {
                        if (!pending.advance(budget)) return false;
                        prepared = true;
                    }
                    if (!budget.trySpend()) return false;
                    observations.set(index, request.withPreparedDomain(pending.completedValue()));
                    pending = null;
                    prepared = false;
                    index++;
                }
                return true;
            }

            public Void completedValue() {
                if (index < observations.size()) throw new IllegalStateException("Observation domains are incomplete");
                return null;
            }

            public void cancel() {
                if (pending != null) pending.cancel();
            }
        };
    }

    public List<StatusApplication> statusApplications() {
        return List.copyOf(statusApplications);
    }

    public List<KnowledgeGrant> knowledgeGrants() {
        return List.copyOf(knowledgeGrants);
    }

    public List<ExecutionEffect> executions() { return List.copyOf(executions); }
    public List<RoleTransformEffect> transformations() { return List.copyOf(transformations); }
    public List<ScheduledLethalCommitment> scheduledLethals() { return List.copyOf(scheduledLethals); }
    public List<ExecutionWinCommitment> executionWins() { return List.copyOf(executionWins); }
    public List<ExecutionRegistrationWinCommitment> executionRegistrationWins() { return List.copyOf(executionRegistrationWins); }
    public List<ExecutionPardonCommitment> executionPardons() { return List.copyOf(executionPardons); }
    public List<ReviveEffect> revivals() { return List.copyOf(revivals); }
    public List<StatusRemoval> statusRemovals() { return List.copyOf(statusRemovals); }
    public List<RoleMemoryEffect> roleMemoryEffects() { return List.copyOf(roleMemoryEffects); }
    public List<RoleMemorySetEffect> roleMemorySets() { return List.copyOf(roleMemorySets); }
    public List<RoleMemoryRemoveEffect> roleMemoryRemovals() { return List.copyOf(roleMemoryRemovals); }
    public List<AbilityMemoryEffect> abilityMemoryEffects() { return List.copyOf(abilityMemoryEffects); }
    public List<NominationPlacementEffect> nominationPlacementEffects() { return List.copyOf(nominationPlacementEffects); }
}
