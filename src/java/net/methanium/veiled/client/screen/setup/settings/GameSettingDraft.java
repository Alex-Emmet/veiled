package net.methanium.veiled.client.screen.setup.settings;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.methanium.veiled.network.payload.setup.settings.ApplyGameSettingOverridesPayload;
import net.methanium.veiled.network.view.setup.settings.GameSettingEntryView;

public final class GameSettingDraft {
    public record Snapshot(Map<String, String> values, Set<String> dirty, Set<String> clear) {
        public Snapshot { values = Map.copyOf(values); dirty = Set.copyOf(dirty); clear = Set.copyOf(clear); }
    }
    private final Map<String, String> values = new HashMap<>();
    private final Set<String> dirty = new HashSet<>();
    private final Set<String> clear = new HashSet<>();
    private final Map<String, Long> sequences = new HashMap<>();
    private long sequence;
    private final Runnable changed;
    private final java.util.function.BooleanSupplier editable;
    GameSettingDraft() { this(() -> {}, () -> true); }
    public GameSettingDraft(Runnable changed, java.util.function.BooleanSupplier editable) { this.changed = changed; this.editable = editable; }
    public void edit(String id, String value) {
        if (!editable.getAsBoolean()) return;
        values.put(id, value); dirty.add(id); clear.remove(id); sequences.put(id, ++sequence); changed.run();
    }
    public void reset(String id) {
        if (!editable.getAsBoolean()) return;
        values.remove(id); dirty.remove(id); clear.add(id); sequences.put(id, ++sequence); changed.run();
    }
    public void clear() { values.clear(); dirty.clear(); clear.clear(); sequences.clear(); }
    public Set<String> changedIds() {
        var ids = new HashSet<>(dirty);
        ids.addAll(clear);
        return ids;
    }
    public void retain(Set<String> ids) {
        values.keySet().retainAll(ids); dirty.retainAll(ids); clear.retainAll(ids); sequences.keySet().retainAll(ids);
    }
    public Snapshot snapshot() { return new Snapshot(values, dirty, clear); }
    public void restore(Snapshot snapshot) {
        clear();
        values.putAll(snapshot.values()); dirty.addAll(snapshot.dirty()); clear.addAll(snapshot.clear());
        dirty.forEach(id -> sequences.put(id, ++sequence));
        clear.forEach(id -> sequences.put(id, ++sequence));
    }
    public String value(GameSettingEntryView entry) {
        if (clear.contains(entry.id())) return entry.mapDefaultInputValue();
        return values.getOrDefault(entry.id(), entry.inputValue());
    }
    public boolean changing(String id) { return dirty.contains(id) || clear.contains(id); }
    boolean invalid(String id) { return dirty.contains(id) && !validInput(id, values.get(id)); }
    public boolean valid() { return dirty.stream().noneMatch(this::invalid); }
    public boolean empty() { return dirty.isEmpty() && clear.isEmpty(); }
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
    public List<ApplyGameSettingOverridesPayload.Change> changes() {
        var result = new java.util.ArrayList<ApplyGameSettingOverridesPayload.Change>();
        clear.stream().sorted().forEach(id -> result.add(new ApplyGameSettingOverridesPayload.Change(id, true, "")));
        dirty.stream().sorted().forEach(id -> result.add(new ApplyGameSettingOverridesPayload.Change(id, false, values.get(id))));
        return List.copyOf(result);
    }
    private static boolean validInput(String id, String value) {
        return GameSettingWidgetFactory.validInput(net.methanium.veiled.config.settings.GameSettingCatalog.require(id), value);
    }
}
