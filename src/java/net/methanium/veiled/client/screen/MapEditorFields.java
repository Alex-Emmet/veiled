package net.methanium.veiled.client.screen;

import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.events.GuiEventListener;

final class MapEditorFields {
    private final Map<String, String> pending = new HashMap<>();
    private final Map<String, EditBox> widgets = new HashMap<>();
    private String focused;
    private int cursor;

    void rememberFocus(GuiEventListener focus) {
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
        if (savedValue.equals(pending.get(key))) pending.remove(key);
        box.setValue(pending.getOrDefault(key, savedValue));
        box.setResponder(value -> {
            if (value.equals(savedValue)) pending.remove(key);
            else pending.put(key, value);
        });
        widgets.put(key, box);
    }

    EditBox focusedBox() {
        EditBox box = widgets.get(focused);
        if (box != null) box.setCursorPosition(Math.min(cursor, box.getValue().length()));
        return box;
    }
}
