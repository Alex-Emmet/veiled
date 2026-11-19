package net.methanium.veiled.client.screen.cartography.workspace;

import net.methanium.veiled.client.screen.*;

import java.util.Map;
import java.util.function.Predicate;
import net.methanium.veiled.map.authoring.MapEditorAction;

interface CartographyInspectorFields {
    interface Binding {
        CartographyEditorForms.FormKey key();
        String value(String name);
        int number(String name);
        double decimal(String name);
        Map<String, String> values();
        boolean pending();
        void set(String name, String value);
        void field(String translationKey, String initial, int maxLength, Predicate<String> validator);
        boolean apply(MapEditorAction action, Runnable onAccepted);
    }

    Binding bind(CartographyEditorForms.FormKey key, Object authoritativeBaseline, long revision);
}
