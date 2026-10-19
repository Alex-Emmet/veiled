package net.methanium.veiled.client.screen;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.methanium.veiled.network.payload.ApplyGameSettingOverridesPayload;
import net.methanium.veiled.network.view.GameSettingEntryView;

final class GameSettingDraft {
    private final Map<String, String> values = new HashMap<>();
    private final Set<String> dirty = new HashSet<>();
    private final Set<String> clear = new HashSet<>();
    void edit(String id, String value) { values.put(id, value); dirty.add(id); clear.remove(id); }
    void reset(String id) { values.remove(id); dirty.remove(id); clear.add(id); }
    String value(GameSettingEntryView entry) {
        if (clear.contains(entry.id())) return entry.mapDefaultInputValue();
        return values.getOrDefault(entry.id(), entry.inputValue());
    }
    boolean changing(String id) { return dirty.contains(id) || clear.contains(id); }
    boolean invalid(String id) { return dirty.contains(id) && !validInput(id, values.get(id)); }
    boolean valid() { return dirty.stream().noneMatch(this::invalid); }
    boolean empty() { return dirty.isEmpty() && clear.isEmpty(); }
    void discard(List<GameSettingEntryView> entries) {
        for (var entry : entries) { values.remove(entry.id()); dirty.remove(entry.id()); clear.remove(entry.id()); }
    }
    void reconcile(List<GameSettingEntryView> entries) {
        for (var entry : entries) {
            if (clear.contains(entry.id()) && !entry.overridden()) clear.remove(entry.id());
            if (dirty.contains(entry.id()) && entry.overridden() && !invalid(entry.id())) {
                var key = net.methanium.veiled.config.GameSettingCatalog.require(entry.id());
                if (key.parse(values.get(entry.id())).equals(key.parse(entry.inputValue()))) {
                    dirty.remove(entry.id()); values.remove(entry.id());
                }
            }
        }
    }
    List<ApplyGameSettingOverridesPayload.Change> changes() {
        var result = new java.util.ArrayList<ApplyGameSettingOverridesPayload.Change>();
        clear.stream().sorted().forEach(id -> result.add(new ApplyGameSettingOverridesPayload.Change(id, true, "")));
        dirty.stream().sorted().forEach(id -> result.add(new ApplyGameSettingOverridesPayload.Change(id, false, values.get(id))));
        return List.copyOf(result);
    }
    private static boolean validInput(String id, String value) {
        try {
            Object parsed = net.methanium.veiled.config.GameSettingCatalog.require(id).parse(value);
            return !(parsed instanceof Double number) || Double.isFinite(number);
        } catch (RuntimeException ignored) { return false; }
    }
}
