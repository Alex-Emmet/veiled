package net.methanium.veiled.client.screen.cartography.editor;

import net.methanium.veiled.client.screen.*;

import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.events.GuiEventListener;

final class MapEditorFields {
    record FieldDraft(String localValue, String baselineValue, String serverValue) {
        boolean conflicted() { return !serverValue.equals(baselineValue) && !localValue.equals(serverValue); }
    }
    private final Map<String, FieldDraft> pending = new HashMap<>();
    private final Map<String, EditBox> widgets = new HashMap<>();
    private String focused;
    private int cursor;

    void rememberFocus(GuiEventListener focus) {
        if (focus == null) return;
        focused = null;
        widgets.forEach((key, box) -> {
            if (box == focus) {
                focused = key;
                cursor = box.getCursorPosition();
            }
        });
    }

    void begin() { widgets.clear(); }

    void bind(String key, EditBox box, String savedValue) {
        box.setValue(value(key, savedValue));
        box.setResponder(value -> edit(key, value, savedValue));
        widgets.put(key, box);
    }

    String value(String key, String savedValue) {
        reconcile(key, savedValue);
        var draft = pending.get(key);
        return draft == null ? savedValue : draft.localValue();
    }

    void edit(String key, String value, String savedValue) {
        if (value.equals(savedValue)) pending.remove(key);
        else {
            FieldDraft existing = pending.get(key);
            pending.put(key, new FieldDraft(value, existing == null ? savedValue : existing.baselineValue(), savedValue));
        }
    }

    void reconcile(String key, String serverValue) {
        FieldDraft draft = pending.get(key);
        if (draft == null) return;
        if (draft.localValue().equals(serverValue)) pending.remove(key);
        else pending.put(key, new FieldDraft(draft.localValue(), draft.baselineValue(), serverValue));
    }

    Map<String, FieldDraft> conflicts() {
        var conflicts = new java.util.TreeMap<String, FieldDraft>();
        pending.forEach((key, draft) -> { if (draft.conflicted()) conflicts.put(key, draft); });
        return conflicts;
    }

    boolean hasPending() { return !pending.isEmpty(); }
    java.util.Set<String> pendingKeys() { return java.util.Set.copyOf(pending.keySet()); }
    java.util.List<String> pendingFieldKeys() { return pending.keySet().stream().sorted().toList(); }
    int pendingCount() { return pending.size(); }
    boolean canPublish() { return pending.isEmpty(); }
    boolean conflicted(String key) { var draft = pending.get(key); return draft != null && draft.conflicted(); }
    void acceptServer(String key) { pending.remove(key); }
    void keepLocalAndRebase(String key) {
        FieldDraft draft = pending.get(key);
        if (draft != null) pending.put(key, new FieldDraft(draft.localValue(), draft.serverValue(), draft.serverValue()));
    }

    EditBox focusedBox() {
        EditBox box = widgets.get(focused);
        if (box != null) box.setCursorPosition(Math.min(cursor, box.getValue().length()));
        return box;
    }

    void focus(String key) {
        focused = key;
        cursor = pending.containsKey(key) ? pending.get(key).localValue().length() : 0;
    }
}
