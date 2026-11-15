package net.methanium.veiled.client.screen;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.methanium.veiled.network.payload.setup.ApplyGameSettingOverridesPayload;
import net.methanium.veiled.network.view.GameSettingEntryView;

final class GameSettingDraft {
    record Snapshot(Map<String, String> values, Set<String> dirty, Set<String> clear) {
        Snapshot { values = Map.copyOf(values); dirty = Set.copyOf(dirty); clear = Set.copyOf(clear); }
    }
    private final Map<String, String> values = new HashMap<>();
    private final Set<String> dirty = new HashSet<>();
    private final Set<String> clear = new HashSet<>();
    private final Map<String, Long> sequences = new HashMap<>();
    private long sequence;
    private final Runnable changed;
    private final java.util.function.BooleanSupplier editable;
    GameSettingDraft() { this(() -> {}, () -> true); }
    GameSettingDraft(Runnable changed, java.util.function.BooleanSupplier editable) { this.changed = changed; this.editable = editable; }
    void edit(String id, String value) {
        if (!editable.getAsBoolean()) return;
        values.put(id, value); dirty.add(id); clear.remove(id); sequences.put(id, ++sequence); changed.run();
    }
    void reset(String id) {
        if (!editable.getAsBoolean()) return;
        values.remove(id); dirty.remove(id); clear.add(id); sequences.put(id, ++sequence); changed.run();
    }
    void clear() { values.clear(); dirty.clear(); clear.clear(); sequences.clear(); }
    Snapshot snapshot() { return new Snapshot(values, dirty, clear); }
    void restore(Snapshot snapshot) {
        clear();
        values.putAll(snapshot.values()); dirty.addAll(snapshot.dirty()); clear.addAll(snapshot.clear());
        dirty.forEach(id -> sequences.put(id, ++sequence));
        clear.forEach(id -> sequences.put(id, ++sequence));
    }
    String value(GameSettingEntryView entry) {
        if (clear.contains(entry.id())) return entry.mapDefaultInputValue();
        return values.getOrDefault(entry.id(), entry.inputValue());
    }
    boolean changing(String id) { return dirty.contains(id) || clear.contains(id); }
    boolean invalid(String id) { return dirty.contains(id) && !validInput(id, values.get(id)); }
    boolean valid() { return dirty.stream().noneMatch(this::invalid); }
    boolean empty() { return dirty.isEmpty() && clear.isEmpty(); }
    void discard(List<GameSettingEntryView> entries) {
        for (var entry : entries) { values.remove(entry.id()); dirty.remove(entry.id()); clear.remove(entry.id()); sequences.remove(entry.id()); }
    }
    Map<String, Long> submittedSequences() { return Map.copyOf(sequences); }
    void acknowledge(Map<String, Long> submitted) {
        submitted.forEach((id, version) -> {
            if (!version.equals(sequences.get(id))) return;
            values.remove(id); dirty.remove(id); clear.remove(id); sequences.remove(id);
        });
    }
    List<ApplyGameSettingOverridesPayload.Change> changes() {
        var result = new java.util.ArrayList<ApplyGameSettingOverridesPayload.Change>();
        clear.stream().sorted().forEach(id -> result.add(new ApplyGameSettingOverridesPayload.Change(id, true, "")));
        dirty.stream().sorted().forEach(id -> result.add(new ApplyGameSettingOverridesPayload.Change(id, false, values.get(id))));
        return List.copyOf(result);
    }
    private static boolean validInput(String id, String value) {
        return GameSettingWidgetFactory.validInput(net.methanium.veiled.config.GameSettingCatalog.require(id), value);
    }
}
