package net.methanium.veiled.game.mechanics.action.resolution;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.game.history.FactContext;
import net.methanium.veiled.game.history.MatchLedger;
import net.methanium.veiled.game.history.action.ActionExecutionId;
import net.methanium.veiled.game.history.action.ActionInterruption;
import net.methanium.veiled.game.history.action.ActionResolutionRecord;
import net.methanium.veiled.game.history.action.ActionResolutionStatus;
import net.methanium.veiled.game.session.state.MatchPhase;

public final class ActionExecutionTracker {
    private static final int FINALIZATIONS_PER_TICK = 64;

    private record Selection(UUID actor, UUID instance, String ability, int round, MatchPhase phase) {}

    private static final class Execution {
        final Selection selection;
        ResolutionAccumulator effects;
        ActionInterruption.Stage stage = ActionInterruption.Stage.EVALUATION;
        boolean complete;

        Execution(Selection selection) { this.selection = selection; }
    }

    private final MatchLedger ledger;
    private final LinkedHashMap<ActionExecutionId, Execution> pending = new LinkedHashMap<>();
    private ActionInterruption.Cause terminalCause;
    private UUID incidentId;
    private boolean attempted;
    private long finalizationTick;

    public ActionExecutionTracker(MatchLedger ledger) { this.ledger = ledger; }

    void begin(ActionExecutionId id, UUID actor, UUID instance, String ability, int round, MatchPhase phase) {
        requireOpen(id);
        if (pending.putIfAbsent(id, new Execution(new Selection(actor, instance, ability, round, phase))) != null)
            throw new IllegalStateException("Action already began: " + id);
    }

    public void evaluated(AbilityResolution result, FactContext context) {
        var id = result.executionId();
        requireOpen(id);
        var selection = new Selection(result.intent().actorId(), result.selectedAbilityInstanceId(), result.selectedAbilityId(),
            result.selectedRound() == null ? context.round() : result.selectedRound(),
            result.selectedPhase() == null ? context.phase() : result.selectedPhase());
        var entry = pending.computeIfAbsent(id, ignored -> new Execution(selection));
        if (!entry.selection.equals(selection) || entry.effects != null && entry.effects != result.effects())
            throw new IllegalStateException("Action evaluation identity changed: " + id);
        entry.effects = result.effects();
    }

    void applying(AbilityResolution result, FactContext context) {
        evaluated(result, context);
        var entry = pending.get(result.executionId());
        if (entry.stage != ActionInterruption.Stage.EVALUATION)
            throw new IllegalStateException("Action application already began: " + result.executionId());
        entry.stage = ActionInterruption.Stage.APPLICATION;
    }

    void completed(AbilityResolution result) { pending.get(result.executionId()).complete = true; }

    void recordCompleted(FactContext context, ActionExecutionId id) {
        var entry = pending.get(id);
        if (entry == null || !entry.complete) throw new IllegalStateException("Action application is incomplete: " + id);
        record(context, id, entry, completedStatus(entry), null);
    }

    public boolean canRecordCancellation(ActionExecutionId id) {
        return !pending.containsKey(id) && !ledger.actionResolved(id);
    }

    private void requireOpen(ActionExecutionId id) {
        if (terminalCause != null || ledger.actionResolved(id)) throw new IllegalStateException("Action is closed: " + id);
    }

    public void terminate(ActionInterruption.Cause cause, UUID incident) {
        if (terminalCause != null) return;
        terminalCause = cause;
        incidentId = incident;
    }

    public boolean terminalPrepared() { return terminalCause == null || pending.isEmpty(); }

    public void advanceTerminal(long tick, FactContext context) {
        if (terminalPrepared() || attempted && finalizationTick == tick) return;
        attempted = true;
        finalizationTick = tick;
        finishSlice(context, () -> true);
    }

    public void finishSlice(FactContext context, java.util.function.BooleanSupplier mayStart) {
        if (terminalPrepared()) return;
        for (int count = 0; count < FINALIZATIONS_PER_TICK && !pending.isEmpty() && mayStart.getAsBoolean(); count++) {
            var next = pending.firstEntry();
            var entry = next.getValue();
            if (entry.complete) recordCompleted(context, next.getKey());
            else record(context, next.getKey(), entry, ActionResolutionStatus.INTERRUPTED,
                new ActionInterruption(terminalCause, entry.stage, incidentId, entry.effects != null && entry.effects.wasApplied()));
        }
    }

    private static ActionResolutionStatus completedStatus(Execution entry) {
        if (entry.effects.invalidated()) return ActionResolutionStatus.INVALIDATED;
        return entry.effects.wasApplied() ? ActionResolutionStatus.APPLIED : ActionResolutionStatus.NO_EFFECT;
    }

    void recordExcluded(FactContext context, AbilityResolution result) {
        evaluated(result, context);
        var id = result.executionId();
        var entry = pending.get(id);
        if (result.successful()) record(context, id, entry, ActionResolutionStatus.INTERRUPTED,
            new ActionInterruption(ActionInterruption.Cause.MATCH_ENDED, entry.stage, null, false));
        else record(context, id, entry, completedStatus(entry), null);
    }

    private void record(FactContext context, ActionExecutionId id, Execution execution,
            ActionResolutionStatus status, ActionInterruption interruption) {
        var selection = execution.selection;
        var facts = execution.effects == null ? List.<Long>of() : execution.effects.committedFactIds();
        ledger.actionResolution(context, new ActionResolutionRecord(id, selection.actor(), selection.instance(),
            selection.ability(), selection.round(), selection.phase(), status, facts, interruption));
        pending.remove(id);
    }
}
