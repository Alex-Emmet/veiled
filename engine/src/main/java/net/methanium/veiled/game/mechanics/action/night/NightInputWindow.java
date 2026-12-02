package net.methanium.veiled.game.mechanics.action.night;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.methanium.veiled.game.knowledge.information.lunatic.DecisionOrigin;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.action.intent.NightSelection;
import net.methanium.veiled.game.mechanics.action.intent.NightChoice;

final class NightInputWindow {
    record Accepted(NightDecisionState state, AbilityTarget target, DecisionOrigin origin) {}

    private static final class Entry {
        NightChoice choice;
        NightSelection selection;
        AbilityTarget completed;
        Accepted accepted;
        boolean reserved;
        Long deadline;
        boolean automaticPassCancelled;
    }

    private final Map<UUID, Entry> entries = new HashMap<>();
    private final Map<UUID, Entry> selected = new HashMap<>();
    private Entry entry(UUID id) { return entries.computeIfAbsent(id, ignored -> new Entry()); }
    NightChoice choice(UUID id) { var value = entries.get(id); return value == null ? null : value.choice; }
    void choose(UUID id, NightChoice choice) {
        if (choice instanceof NightChoice.Passed) clearSelection(id);
        entry(id).choice = choice;
    }
    void clearChoice(UUID id) {
        clearSelection(id);
        var value = entries.get(id);
        if (value != null) value.choice = null;
    }
    NightSelection selection(UUID id) { var value = entries.get(id); return value == null ? null : value.selection; }
    void select(UUID id, NightSelection selection) { var value = entry(id); value.selection = selection; selected.put(id, value); }
    void clearSelection(UUID id) { var value = selected.remove(id); if (value != null) value.selection = null; }
    List<NightSelection> selections() { return selected.values().stream().map(value -> value.selection).toList(); }
    void clearSelections() { selected.values().forEach(value -> value.selection = null); selected.clear(); }
    AbilityTarget completed(UUID id) { var value = entries.get(id); return value == null ? null : value.completed; }
    void complete(UUID id, AbilityTarget target) { entry(id).completed = target; }
    boolean isCompleted(UUID id) { return completed(id) != null; }
    Accepted accepted(UUID id) { var value = entries.get(id); return value == null ? null : value.accepted; }
    void accept(UUID id, Accepted accepted) { entry(id).accepted = accepted; }
    boolean reserved(UUID id) { var value = entries.get(id); return value != null && value.reserved; }
    boolean reserve(UUID id) { var value = entry(id); if (value.reserved) return false; value.reserved = true; return true; }
    boolean release(UUID id) { var value = entries.get(id); if (value == null || !value.reserved) return false; value.reserved = false; return true; }
    Long deadline(UUID id) { var value = entries.get(id); return value == null ? null : value.deadline; }
    void deadline(UUID id, long deadline) { entry(id).deadline = deadline; }
    boolean removeDeadline(UUID id) { var value = entries.get(id); if (value == null || value.deadline == null) return false; value.deadline = null; return true; }
    boolean automaticPassCancelled(UUID id) { var value = entries.get(id); return value != null && value.automaticPassCancelled; }
    void cancelAutomaticPass(UUID id) { var value = entry(id); value.deadline = null; value.automaticPassCancelled = true; }
    void clear() { entries.clear(); selected.clear(); }
}
