package net.methanium.veiled.client.screen.cartography.workspace;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.client.editor.*;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import net.methanium.veiled.client.editor.CartographyEditClient;
import net.methanium.veiled.client.editor.ClientMapEditorState;
import net.methanium.veiled.map.authoring.MapEditorAction;
import net.minecraft.network.chat.Component;

final class CartographyInspectorFormHost {
    interface FieldPort {
        void add(CartographyEditorForms.FormDraft draft, String key, String initial, int limit, Predicate<String> validator);
    }

    private final CartographyEditorForms forms = new CartographyEditorForms();
    private final CartographyFormSubmissions submissions = new CartographyFormSubmissions(CartographyEditClient::status);
    private final FieldPort fieldPort;
    private final Function<MapEditorAction, CartographyEditClient.SubmissionTicket> submit;
    private final Consumer<String> error;
    private final Runnable rebuild;
    private Map<String, String> values = new HashMap<>();
    record BoundForm(CartographyEditorForms.FormKey key, Object baseline, long revision) {}
    private final Map<CartographyEditorForms.FormKey, BoundForm> bindings = new java.util.LinkedHashMap<>();

    void beginBindings() { bindings.clear(); }
    java.util.List<BoundForm> conflictedBindings() {
        return bindings.values().stream().filter(binding -> forms.conflicted(binding.key())).toList();
    }

    CartographyInspectorFormHost(FieldPort fieldPort, Function<MapEditorAction, CartographyEditClient.SubmissionTicket> submit,
            Consumer<String> error, Runnable rebuild) {
        this.fieldPort = fieldPort;
        this.submit = submit;
        this.error = error;
        this.rebuild = rebuild;
    }

    CartographyEditorForms forms() { return forms; }
    Map<String, String> values() { return values; }
    void clearCurrent() { values = new HashMap<>(); }
    boolean openCurrent(CartographyEditorForms.FormKey key, Object baseline, long revision) {
        values = forms.open(key, baseline, revision).values();
        return forms.conflicted(key);
    }
    boolean tick() { return submissions.tick(forms); }
    boolean takeRejected() { return submissions.takeRejected(); }

    CartographyInspectorFields fields() {
        return (key, baseline, revision) -> {
            bindings.put(key, new BoundForm(key, baseline, revision));
            var draft = forms.open(key, baseline, revision);
            return new CartographyInspectorFields.Binding() {
                @Override public CartographyEditorForms.FormKey key() { return key; }
                @Override public String value(String name) { return draft.value(name); }
                @Override public int number(String name) { return Integer.parseInt(value(name)); }
                @Override public double decimal(String name) { return Double.parseDouble(value(name)); }
                @Override public Map<String, String> values() { return draft.values(); }
                @Override public boolean pending() { return draft.pending(); }
                @Override public void set(String name, String value) { draft.setValue(name, value); }
                @Override public void field(String name, String initial, int limit, Predicate<String> validator) {
                    fieldPort.add(draft, name, initial, limit, validator);
                }
                @Override public boolean apply(MapEditorAction action, Runnable onAccepted) {
                    return applyForm(key, action, onAccepted);
                }
            };
        };
    }

    private boolean applyForm(CartographyEditorForms.FormKey key, MapEditorAction action, Runnable onAccepted) {
        var draft = forms.draft(key);
        if (draft == null || draft.pending()) return false;
        if (draft.conflicted() || draft.objectMissing()) {
            error.accept(Component.translatable("screen.veiled.cartography.form_conflict").getString());
            return false;
        }
        if (submissions.pending() || !ClientMapEditorState.cartographyReady()) return false;
        var ticket = submit.apply(action);
        if (ticket == null) return false;
        forms.beginSubmission(key, ticket);
        if (!submissions.begin(ticket, key, onAccepted)) {
            forms.reject(key);
            return false;
        }
        rebuild.run();
        return true;
    }
}
