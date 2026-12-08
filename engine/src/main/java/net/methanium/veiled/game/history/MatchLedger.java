package net.methanium.veiled.game.history;

import net.methanium.veiled.game.mechanics.death.model.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.history.action.AbilityDecisionRecord;
import net.methanium.veiled.game.history.action.ActionExecutionId;
import net.methanium.veiled.game.history.action.ActionResolutionRecord;
import net.methanium.veiled.game.history.action.DeferredChoiceCommitted;
import net.methanium.veiled.game.history.action.PublicActionRecord;
import net.methanium.veiled.game.history.action.PublicActionMarker;
import net.methanium.veiled.game.history.index.MeetingRuleIndex;
import net.methanium.veiled.game.knowledge.presentation.ActionPresentationRegistry;
import net.methanium.veiled.game.knowledge.presentation.PublicDeathAnnouncement;
import net.methanium.veiled.game.knowledge.presentation.PublicDeclaration;
import net.methanium.veiled.game.mechanics.action.effect.knowledge.PublicNoticeEffect;
import net.methanium.veiled.game.history.information.GrimoireOpportunityRecord;
import net.methanium.veiled.game.history.information.KnowledgeGrantRecord;
import net.methanium.veiled.game.history.information.ObservationLedgerRecord;
import net.methanium.veiled.game.history.life.ExecutionRecord;
import net.methanium.veiled.game.history.life.NightLethalAttemptRecord;
import net.methanium.veiled.game.history.life.NightProtectionRecord;
import net.methanium.veiled.game.history.life.NightStatusApplicationRecord;
import net.methanium.veiled.game.history.life.RevivalRecord;
import net.methanium.veiled.game.history.meeting.MeetingRecord;
import net.methanium.veiled.game.history.meeting.NominationRecord;
import net.methanium.veiled.game.history.meeting.QualificationBlockRecord;
import net.methanium.veiled.game.history.meeting.VoteBoardRejectionReason;
import net.methanium.veiled.game.history.meeting.VoteOutcomeRecord;
import net.methanium.veiled.game.history.meeting.VoteRecord;
import net.methanium.veiled.game.history.outcome.MatchOutcomeRecord;
import net.methanium.veiled.game.history.output.FinalHistorySnapshot;
import net.methanium.veiled.game.history.output.FinalResultSnapshot;
import net.methanium.veiled.game.history.role.PlayerInitialState;
import net.methanium.veiled.game.history.role.RoleChangeRecord;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.mechanics.death.model.DeathRecord;
import net.methanium.veiled.game.knowledge.information.delivery.Observation;
import net.methanium.veiled.game.mechanics.resolution.SegmentedList;
import net.methanium.veiled.game.mechanics.meeting.voting.state.FirstYesVoteRule;
import net.methanium.veiled.game.mechanics.schedule.ScheduledDeath;

public final class MatchLedger implements HistoryView {
    private final SegmentedList.Builder<RecordedFact<?>> timeline = new SegmentedList.Builder<>();
    private final java.util.Map<Class<?>, FactProjection<?>> projections = new java.util.HashMap<>();
    private final java.util.Map<Class<?>, FactProjection<?>> polymorphicProjections = new java.util.HashMap<>();
    private final java.util.Map<UUID, List<RecordedFact<RoleChangeRecord>>> changesByPlayer = new java.util.HashMap<>();
    private final java.util.Map<Integer, SegmentedList.Builder<RecordedFact<AbilityDecisionRecord>>> decisionsByRound = new java.util.HashMap<>();
    private final java.util.Map<UUID, java.util.NavigableMap<Long, RecordedFact<?>>> lifeByPlayer = new java.util.HashMap<>();
    private final java.util.Map<UUID, Long> latestDeathTicks = new java.util.HashMap<>();
    private final java.util.Map<UUID, Long> latestDeathFactIds = new java.util.HashMap<>();
    private final Set<UUID> scheduledDeathVictims = new HashSet<>();
    private final MeetingRuleIndex meetingRules = new MeetingRuleIndex();
    private long firstDeath = Long.MAX_VALUE;
    private long firstOutcomeFactId;

    private static final class FactProjection<T> {
        private final Class<T> type;
        private final SegmentedList.Builder<RecordedFact<T>> entries = new SegmentedList.Builder<>();
        private final SegmentedList.Builder<T> values = new SegmentedList.Builder<>();
        FactProjection(Class<T> type) { this.type = type; }
        @SuppressWarnings("unchecked")
        void append(RecordedFact<?> fact) {
            if (!type.isInstance(fact.value())) return;
            entries.add((RecordedFact<T>) fact);
            values.add(type.cast(fact.value()));
        }
    }

    @SuppressWarnings("unchecked")
    private <T> FactProjection<T> projection(Class<T> type) {
        var index = type.isRecord() ? projections : polymorphicProjections;
        return (FactProjection<T>) index.computeIfAbsent(type, ignored -> {
            var projection = new FactProjection<>(type);
            if (!type.isRecord()) timeline().forEach(projection::append);
            return projection;
        });
    }

    public <T> List<RecordedFact<T>> facts(Class<T> type) {
        return projection(type).entries.snapshot();
    }

    public <T> List<RecordedFact<T>> factsAfter(Class<T> type, long exclusiveFactId) {
        var values = facts(type);
        int low = 0;
        int high = values.size();
        while (low < high) {
            int middle = low + (high - low) / 2;
            if (values.get(middle).id() <= exclusiveFactId) low = middle + 1;
            else high = middle;
        }
        return values.subList(low, values.size());
    }

    public List<FirstYesVoteRule> meetingRulesForVoter(int round, UUID voter) {
        return meetingRules.rulesForVoter(round, voter);
    }

    public boolean meetingRuleConsumed(int round, String ruleId) {
        return meetingRules.consumed(round, ruleId);
    }

    public void advanceMeetingRound(int round) { meetingRules.advanceRound(round); }

    public boolean hasScheduledDeathHistory(UUID victim) { return scheduledDeathVictims.contains(victim); }

    public <T> List<T> factValues(Class<T> type) {
        return projection(type).values.snapshot();
    }
    public Optional<RecordedFact<?>> fact(long id) {
        return id < 1 || id > timeline.size() ? Optional.empty() : Optional.of(timeline.get((int)(id - 1)));
    }
    public List<RecordedFact<RoleChangeRecord>> roleChangesFor(UUID player) {
        return List.copyOf(changesByPlayer.getOrDefault(player, List.of()));
    }
    public List<RecordedFact<AbilityDecisionRecord>> decisionsInContextRound(int round) {
        var decisions = decisionsByRound.get(round);
        return decisions == null ? List.of() : decisions.snapshot();
    }
    public boolean anyDeathBefore(long exclusiveFactId) { return firstDeath < exclusiveFactId; }
    private java.util.function.LongConsumer factCapture;
    private final java.util.Map<ActionExecutionId, RecordedFact<?>> resolvedActions = new java.util.HashMap<>();
    private final java.util.Map<Long, RecordedFact<PublicActionRecord>> publicChoices = new java.util.HashMap<>();

    public boolean actionResolved(ActionExecutionId id) { return resolvedActions.containsKey(id); }
    public void actionResolution(FactContext context, ActionResolutionRecord record) {
        append(context, record);
    }

    public interface FactCapture extends AutoCloseable { @Override void close(); }

    public FactCapture captureFacts(java.util.function.LongConsumer capture) {
        var previous = factCapture;
        factCapture = capture;
        return () -> factCapture = previous;
    }
    private final List<NominationRecord> nominations = new ArrayList<>();
    private final List<VoteRecord> votes = new ArrayList<>();
    private final List<ExecutionRecord> executions = new ArrayList<>();
    private final SegmentedList.Builder<DeathRecord> deaths = new SegmentedList.Builder<>();
    private final java.util.Map<UUID, DeathRecord> latestDeaths = new java.util.HashMap<>();
    private final List<MeetingRecord> meetings = new ArrayList<>();
    private final List<RoleChangeRecord> roleChanges = new ArrayList<>();
    private final SegmentedList.Builder<PublicActionRecord> publicActions = new SegmentedList.Builder<>();
    private final SegmentedList.Builder<PublicDeclaration> publicDeclarations = new SegmentedList.Builder<>();
    private final java.util.Map<Integer, java.util.Set<PublicNoticeEffect>> declarationsByRound = new java.util.HashMap<>();
    private final java.util.Map<String, java.util.Set<UUID>> actionMarkerPlayers = new java.util.LinkedHashMap<>();
    private int actionMarkerRound = -1;
    private final List<NightProtectionRecord> protections = new ArrayList<>();
    private final List<NightLethalAttemptRecord> lethalAttempts = new ArrayList<>();
    private final List<NightStatusApplicationRecord> statusApplications = new ArrayList<>();
    private final List<GrimoireOpportunityRecord> grimoireOpportunities = new ArrayList<>();
    private final List<ObservationLedgerRecord> observations = new ArrayList<>();
    private final java.util.Set<UUID> observationDeliveryIds = new java.util.HashSet<>();
    private final List<VoteOutcomeRecord> voteOutcomes = new ArrayList<>();
    private final List<KnowledgeGrantRecord> knowledgeGrants = new ArrayList<>();
    private final List<AbilityDecisionRecord> abilityDecisions = new ArrayList<>();
    private final List<PlayerInitialState> initialPlayers = new ArrayList<>();
    private MatchOutcomeRecord outcome;
    private <T extends HistoryFact> RecordedFact<T> append(FactContext context, T value) {
        return append(context, value, true);
    }

    @SuppressWarnings("unchecked")
    private <T extends HistoryFact> RecordedFact<T> append(FactContext context, T value, boolean notify) {
        java.util.Objects.requireNonNull(value);
        if (!value.getClass().isRecord()) throw new IllegalArgumentException("History facts must be immutable records");
        if (value instanceof ActionResolutionRecord resolution) {
            var committed = resolvedActions.get(resolution.executionId());
            if (committed != null) {
                if (!committed.value().equals(resolution))
                    throw new IllegalStateException("Conflicting action resolution: " + resolution.executionId());
                return (RecordedFact<T>) committed;
            }
        }
        RecordedFact<T> fact = new RecordedFact<>(latestFactId() + 1, java.util.Objects.requireNonNull(context), value);
        timeline.add(fact);
        if (value instanceof ActionResolutionRecord resolution) resolvedActions.put(resolution.executionId(), fact);
        projection(value.getClass()).append(fact);
        for (var projection : polymorphicProjections.values()) projection.append(fact);
        meetingRules.append(value);
        if (value instanceof RoleChangeRecord change) changesByPlayer.computeIfAbsent(change.player(), ignored -> new ArrayList<>())
            .add(new RecordedFact<>(fact.id(), context, change));
        if (value instanceof AbilityDecisionRecord decision) decisionsByRound.computeIfAbsent(context.round(), ignored -> new SegmentedList.Builder<>())
            .add(new RecordedFact<>(fact.id(), context, decision));
        if (value instanceof DeathRecord death) {
            firstDeath = Math.min(firstDeath, fact.id());
            latestDeathTicks.merge(death.victim(), context.tick(), Math::max);
            latestDeathFactIds.put(death.victim(), fact.id());
            recordLifeFact(death.victim(), fact);
        } else if (value instanceof RevivalRecord revival) {
            recordLifeFact(revival.target(), fact);
        } else if (value instanceof ScheduledDeath death) {
            scheduledDeathVictims.add(death.request().victim());
        }
        if (value instanceof MatchOutcomeRecord && firstOutcomeFactId == 0) firstOutcomeFactId = fact.id();
        if (notify) notifyCapture(fact);
        return fact;
    }

    private void notifyCapture(RecordedFact<?> fact) {
        if (factCapture != null) factCapture.accept(fact.id());
    }

    private static FactContext unspecified() { return new FactContext(0, MatchPhase.STARTING, 0); }

    public List<RecordedFact<?>> timeline() {
        return timeline.snapshot();
    }

    public FinalHistorySnapshot snapshot(FinalResultSnapshot result) {
        return snapshot(result, List.of());
    }

    public FinalHistorySnapshot snapshot(FinalResultSnapshot result, List<PublicDeathAnnouncement> deathAnnouncements) {
        var publicHistory = new FinalHistorySnapshot.PublicHistory(publicActions.snapshot(),
            publicDeclarations.snapshot(), deathAnnouncements);
        return new FinalHistorySnapshot(result, new CommittedTimeline(timeline.snapshot()), publicHistory);
    }

    public boolean diedAfter(java.util.UUID playerId, long tick) {
        var latest = latestDeathTicks.get(playerId);
        return latest != null && latest > tick;
    }

    public boolean diedAfterFact(UUID playerId, long exclusiveFactId) {
        var latest = latestDeathFactIds.get(playerId);
        return latest != null && latest > exclusiveFactId;
    }

    private void recordLifeFact(UUID player, RecordedFact<?> fact) {
        lifeByPlayer.computeIfAbsent(player, ignored -> new java.util.TreeMap<>()).put(fact.id(), fact);
    }

    public List<RecordedFact<?>> lifeFactsNewestFirst(UUID player) {
        var facts = lifeByPlayer.get(player);
        return facts == null ? List.of() : List.copyOf(facts.descendingMap().values());
    }

    public boolean aliveBefore(UUID player, long eventId) {
        var facts = lifeByPlayer.get(player);
        var prior = facts == null ? null : facts.lowerEntry(eventId);
        return prior == null || prior.getValue().value() instanceof RevivalRecord;
    }
    public long latestFactId() { return timeline.size(); }
    public long firstOutcomeFactId() { return firstOutcomeFactId; }

    public void nomination(FactContext context, NominationRecord record) { nominations.add(record); append(context, record); }
    public void nomination(NominationRecord record) { nomination(unspecified(), record); }
    public void vote(FactContext context, VoteRecord record) { votes.add(record); append(context, record); }
    public void vote(VoteRecord record) { vote(unspecified(), record); }
    public void execution(FactContext context, ExecutionRecord record) { executions.add(record); append(context, record); }
    public void execution(ExecutionRecord record) { execution(unspecified(), record); }
    public RecordedFact<DeathRecord> death(FactContext context, DeathRecord record) {
        deaths.add(record);
        latestDeaths.put(record.victim(), record);
        return append(context, record);
    }
    public void death(DeathRecord record) { death(new FactContext(record.round(), record.phase(), 0), record); }
    public void meeting(FactContext context, MeetingRecord record) { meetings.add(record); append(context, record); }
    public void meeting(MeetingRecord record) { meeting(unspecified(), record); }
    public RecordedFact<RoleChangeRecord> roleChanged(FactContext context, RoleChangeRecord record) {
        roleChanges.add(record);
        return append(context, record);
    }
    public void roleChanged(RoleChangeRecord record) { roleChanged(unspecified(), record); }
    public void publicAction(FactContext context, PublicActionRecord record) {
        notifyCapture(commitPublicAction(context, record));
    }

    public RecordedFact<PublicActionRecord> publicChoiceActionOnce(long commitmentFactId, FactContext context,
            PublicActionRecord record) {
        var committed = publicChoices.get(commitmentFactId);
        if (committed != null) {
            if (!committed.value().equals(record))
                throw new IllegalStateException("Conflicting public choice action: " + commitmentFactId);
            return committed;
        }
        var choice = fact(commitmentFactId).orElseThrow(() -> new IllegalArgumentException("Unknown choice commitment"));
        if (!(choice.value() instanceof DeferredChoiceCommitted commitment)
                || !(commitment.answer() instanceof net.methanium.veiled.game.mechanics.prompt.PromptAnswer.Target target)
                || !commitment.owner().equals(record.actor()) || !commitment.abilityId().equals(record.abilityId())
                || !target.value().equals(record.target()) || commitment.selectedAt().round() != record.round()
                || commitment.selectedAt().tick() != record.tick())
            throw new IllegalArgumentException("Public choice action does not match its commitment");
        var published = commitPublicAction(context, record);
        publicChoices.put(commitmentFactId, published);
        notifyCapture(published);
        return published;
    }

    private RecordedFact<PublicActionRecord> commitPublicAction(FactContext context, PublicActionRecord record) {
        String marker = null;
        List<UUID> targets = List.of();
        if (record.round() >= actionMarkerRound && !(record.target() instanceof net.methanium.veiled.game.mechanics.ability.target.AbilityTarget.GuessListTarget)) {
            var presentation = ActionPresentationRegistry.forAbility(record.abilityId());
            targets = record.target().explicitPlayers();
            if (!targets.isEmpty() && (!presentation.publicSentenceKey().isBlank()
                    || presentation.id().equals(ActionPresentationRegistry.MOONCHILD_CHOICE))) {
                marker = presentation.id();
            }
        }
        var fact = append(context, record, false);
        publicActions.add(record);
        if (record.round() > actionMarkerRound) {
            actionMarkerPlayers.clear();
            actionMarkerRound = record.round();
        }
        if (marker != null) actionMarkerPlayers.computeIfAbsent(marker, ignored -> new java.util.HashSet<>()).addAll(targets);
        return fact;
    }
    public void publicAction(PublicActionRecord record) { publicAction(unspecified(), record); }
    public void publicDeclaration(int round, PublicNoticeEffect notice) {
        if (!declarationsByRound.computeIfAbsent(round, ignored -> new java.util.HashSet<>()).add(notice)) return;
        publicDeclarations.add(new PublicDeclaration(publicDeclarations.size() + 1L, round,
            notice.titleTranslationKey(), notice.subtitleTranslationKey(), notice.argument()));
    }

    public void protection(FactContext context, NightProtectionRecord record) { protections.add(record); append(context, record); }
    public void protection(NightProtectionRecord record) { protection(unspecified(), record); }
    public RecordedFact<NightLethalAttemptRecord> lethalAttempt(FactContext context, NightLethalAttemptRecord record) {
        lethalAttempts.add(record);
        return append(context, record);
    }
    public void lethalAttempt(NightLethalAttemptRecord record) { lethalAttempt(unspecified(), record); }
    public void statusApplication(FactContext context, NightStatusApplicationRecord record) { statusApplications.add(record); append(context, record); }
    public void statusApplication(NightStatusApplicationRecord record) { statusApplication(unspecified(), record); }
    public void grimoireOpportunity(FactContext context, GrimoireOpportunityRecord record) { grimoireOpportunities.add(record); append(context, record); }
    public void grimoireOpportunity(GrimoireOpportunityRecord record) { grimoireOpportunity(unspecified(), record); }
    public ObservationLedgerRecord observation(Observation observation) {
        return observation(new FactContext(observation.sourceRound(), observation.sourcePhase(), 0), observation);
    }
    public ObservationLedgerRecord observation(FactContext context, Observation observation) {
        var record = new ObservationLedgerRecord(observation);
        observations.add(record);
        append(context, observation);
        return record;
    }
    public void observationOnce(UUID deliveryId, FactContext context, Observation observation) {
        if (observationDeliveryIds.contains(deliveryId)) return;
        observation(context, observation);
        observationDeliveryIds.add(deliveryId);
    }
    public void knowledgeGrant(FactContext context, KnowledgeGrantRecord record) { knowledgeGrants.add(record); append(context, record); }
    public void abilityDecision(FactContext context, AbilityDecisionRecord record) { abilityDecisions.add(record); append(context, record); }
    public List<KnowledgeGrantRecord> knowledgeGrants() { return List.copyOf(knowledgeGrants); }
    public List<AbilityDecisionRecord> abilityDecisions() { return List.copyOf(abilityDecisions); }
    public List<AbilityDecisionRecord> abilityDecisionsInRound(int round) {
        return decisionsInContextRound(round).stream().map(RecordedFact::value).toList();
    }
    public Optional<AbilityDecisionRecord> selectedAbilityDecision(int round, UUID actor, UUID abilityInstance) {
        return abilityDecisionsInRound(round).stream().filter(record -> record.actor().equals(actor))
            .filter(record -> record.abilityInstanceId().equals(abilityInstance))
            .filter(record -> record.kind() == AbilityDecisionRecord.DecisionKind.SELECTED).findFirst();
    }

    public Optional<AbilityDecisionRecord> selectedAbilityDecision(int round, UUID actor, String abilityId) {
        return abilityDecisionsInRound(round).stream().filter(record -> record.actor().equals(actor))
            .filter(record -> record.abilityId().equals(abilityId))
            .filter(record -> record.kind() == AbilityDecisionRecord.DecisionKind.SELECTED).findFirst();
    }

    public Optional<NominationRecord> nomination(long nominationId) {
        return nominations.stream().filter(record -> record.nominationId() == nominationId).findFirst();
    }

    public <T extends HistoryFact> RecordedFact<T> recordFact(FactContext context, T record) { return append(context, record); }
    public void causalFact(FactContext context, HistoryFact record) { recordFact(context, record); }
    public boolean madeActiveNightDecision(UUID player, int round) {
        return decisionsInContextRound(round).stream().anyMatch(fact -> fact.value().actor().equals(player)
            && fact.value().kind() == AbilityDecisionRecord.DecisionKind.SELECTED);
    }
    public void initialPlayer(FactContext context, PlayerInitialState player) { initialPlayers.add(player); append(context, player); }
    public void initialPlayer(PlayerInitialState player) { initialPlayer(unspecified(), player); }
    public List<PlayerInitialState> initialPlayers() { return List.copyOf(initialPlayers); }
    public void outcome(FactContext context, MatchOutcomeRecord value) { outcome = value; append(context, value); }
    public Optional<MatchOutcomeRecord> outcome() { return Optional.ofNullable(outcome); }
    public VoteOutcomeRecord voteOutcome(int round, long nominationId, long tick, UUID nominee,
            List<UUID> shownYes, List<UUID> effectiveYes, int yesVotes, int requiredVotes,
            Integer scoreRequiredForBoard, boolean qualified, int placementScore, boolean thresholdBypassed,
            List<QualificationBlockRecord> qualificationBlocks, VoteBoardRejectionReason rejectionReason) {
        var record = new VoteOutcomeRecord(round, nominationId, tick, nominee,
            shownYes, effectiveYes, yesVotes, requiredVotes, scoreRequiredForBoard, qualified,
            placementScore, thresholdBypassed, qualificationBlocks, rejectionReason);
        voteOutcomes.add(record);
        append(new FactContext(round, MatchPhase.MEETING, tick), record);
        return record;
    }

    public List<NominationRecord> nominations() { return List.copyOf(nominations); }
    public List<VoteRecord> votes() { return List.copyOf(votes); }
    public List<ExecutionRecord> executions() { return List.copyOf(executions); }
    public List<DeathRecord> deaths() { return deaths.snapshot(); }
    public Optional<DeathRecord> latestDeath(UUID player) {
        return Optional.ofNullable(latestDeaths.get(player));
    }
    public List<MeetingRecord> meetings() { return List.copyOf(meetings); }
    public List<RoleChangeRecord> roleChanges() { return List.copyOf(roleChanges); }
    public List<PublicActionRecord> publicActions() { return publicActions.snapshot(); }
    public int publicActionRevision() { return publicActions.size(); }

    public List<PublicActionMarker> publicActionMarkers(int round) {
        if (round != actionMarkerRound) return List.of();
        return actionMarkerPlayers.entrySet().stream()
            .map(marker -> new PublicActionMarker(marker.getKey(), marker.getValue())).toList();
    }

    public List<PublicActionRecord> publicActionsAfter(int afterRevision, int throughRevision, int limit) {
        if (afterRevision < 0 || throughRevision < afterRevision || throughRevision > publicActionRevision() || limit < 1) {
            throw new IllegalArgumentException("Invalid public action range");
        }
        int end = afterRevision + Math.min(limit, throughRevision - afterRevision);
        return List.copyOf(publicActions.snapshot().subList(afterRevision, end));
    }
    public int publicDeclarationRevision() { return publicDeclarations.size(); }
    public List<PublicDeclaration> publicDeclarations() { return publicDeclarations.snapshot(); }

    public List<PublicDeclaration> publicDeclarationsAfter(int afterRevision, int throughRevision, int limit) {
        if (afterRevision < 0 || throughRevision < afterRevision || throughRevision > publicDeclarationRevision() || limit < 1) {
            throw new IllegalArgumentException("Invalid public declaration range");
        }
        int end = afterRevision + Math.min(limit, throughRevision - afterRevision);
        return List.copyOf(publicDeclarations.snapshot().subList(afterRevision, end));
    }

    public List<NightProtectionRecord> protections() { return List.copyOf(protections); }
    public List<NightLethalAttemptRecord> lethalAttempts() { return List.copyOf(lethalAttempts); }
    public List<NightStatusApplicationRecord> statusApplications() { return List.copyOf(statusApplications); }
    public List<GrimoireOpportunityRecord> grimoireOpportunities() { return List.copyOf(grimoireOpportunities); }
    public List<ObservationLedgerRecord> observations() { return List.copyOf(observations); }
    public List<VoteOutcomeRecord> voteOutcomes() { return List.copyOf(voteOutcomes); }

    public List<NightProtectionRecord> protectionsTonight(int round) {
        return protections.stream().filter(record -> record.round() == round).toList();
    }

    public List<NightLethalAttemptRecord> lethalAttemptsTonight(int round) {
        return lethalAttempts.stream().filter(record -> record.round() == round).toList();
    }

    public List<NightStatusApplicationRecord> statusApplicationsTonight(int round) {
        return statusApplications.stream().filter(record -> record.round() == round).toList();
    }

    public List<GrimoireOpportunityRecord> grimoireOpportunitiesTonight(int round) {
        return grimoireOpportunities.stream().filter(record -> record.round() == round).toList();
    }

    public List<NominationRecord> nominationsInRound(int round) {
        return nominations.stream().filter(value -> value.round() == round).toList();
    }

    public List<VoteRecord> votesInRound(int round) {
        return votes.stream().filter(value -> value.round() == round).toList();
    }

    public List<ExecutionRecord> executionAttemptsInRound(int round) {
        return executions.stream().filter(value -> value.round() == round).toList();
    }

    public List<ExecutionRecord> successfulExecutionsInRound(int round) {
        return executions.stream().filter(value -> value.round() == round).filter(ExecutionRecord::died).toList();
    }

    public List<DeathRecord> deathsInRound(int round) {
        return deaths().stream().filter(value -> value.round() == round).toList();
    }

    public List<DeathRecord> deathsTonight(int round) {
        return deaths().stream().filter(value -> value.round() == round)
            .filter(value -> value.phase() == MatchPhase.NIGHT_RESOLUTION).toList();
    }

    public List<NominationRecord> nominationsToday(int round) { return nominationsInRound(round); }
    public List<VoteRecord> votesToday(int round) { return votesInRound(round); }
    public List<DeathRecord> deathsToday(int round) { return deathsInRound(round); }
    public Optional<ExecutionRecord> lastSuccessfulExecutionInRound(int round) {
        List<ExecutionRecord> values = successfulExecutionsInRound(round);
        return values.isEmpty() ? Optional.empty() : Optional.of(values.get(values.size() - 1));
    }

    public boolean hadSuccessfulExecution(int round) {
        return executions.stream().anyMatch(record -> record.round() == round && record.died());
    }

    public boolean hasMeetingRecord(int round) {
        return meetings.stream().anyMatch(record -> record.round() == round);
    }

    public Optional<MeetingRecord> meetingInRound(int round) {
        return meetings.stream().filter(record -> record.round() == round).findFirst();
    }

}
