package net.methanium.veiled.client.screen.cartography.editor;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.client.editor.*;

import java.util.List;
import net.methanium.veiled.client.editor.ClientMapEditorState;
import net.methanium.veiled.client.editor.MapEditorTools;
import net.methanium.veiled.map.authoring.MapEditorAction;
import net.methanium.veiled.network.view.cartography.MapEditorView;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;

final class MapEditorPublicationControls {
    interface Label { void add(Component text, int x, int y); }
    private final net.minecraft.client.gui.Font font;
    private final java.util.function.Function<Button, Button> add;
    private final Label label;
    private final MapEditorFields fields;
    private final MapEditorLayout layout;
    private final net.minecraft.client.gui.screens.Screen screen;
    private final Component title;
    private final java.util.function.Supplier<java.util.List<? extends net.minecraft.client.gui.components.events.GuiEventListener>> children;
    private final java.util.function.Consumer<net.minecraft.client.gui.screens.Screen> setScreen;
    private final java.util.function.Function<String, Component> fieldName;
    private final java.util.function.Consumer<String> showPendingField;
    private final Runnable refresh;

    MapEditorPublicationControls(net.minecraft.client.gui.Font font, java.util.function.Function<Button, Button> add, Label label,
            MapEditorFields fields, MapEditorLayout layout, net.minecraft.client.gui.screens.Screen screen, Component title,
            java.util.function.Supplier<java.util.List<? extends net.minecraft.client.gui.components.events.GuiEventListener>> children,
            java.util.function.Consumer<net.minecraft.client.gui.screens.Screen> setScreen,
            java.util.function.Function<String, Component> fieldName, java.util.function.Consumer<String> showPendingField, Runnable refresh) {
        this.font = font; this.add = add; this.label = label; this.fields = fields; this.layout = layout;
        this.screen = screen; this.title = title; this.children = children; this.setScreen = setScreen;
        this.fieldName = fieldName; this.showPendingField = showPendingField; this.refresh = refresh;
    }

    int buildSaveTab(MapEditorView view, int x, int y) {
        for (var status : List.of(
                Component.translatable("screen.veiled.map_editor.pending_count", fields.pendingCount()),
                Component.translatable(view.dirty() ? "hud.veiled.map_editor.unsaved" : "hud.veiled.map_editor.saved"),
                Component.translatable("screen.veiled.map_editor.publication_errors", view.issues().stream()
                    .filter(issue -> issue.severity() == net.methanium.veiled.map.validation.IssueSeverity.ERROR).count()))) {
            label.add(status, x, y);
            y += font.split(status, 300).size() * font.lineHeight + 5;
        }
        var sourceRevisions = EditorSavePresentation.sourceRevisions(view.pathSource());
        if (sourceRevisions != null) {
            label.add(sourceRevisions, x, y);
            y += font.split(sourceRevisions, 300).size() * font.lineHeight + 5;
        }
        for (String key : fields.pendingFieldKeys()) {
            add.apply(Button.builder(Component.translatable("screen.veiled.map_editor.review_field", fieldName.apply(key)),
                ignored -> showPendingField.accept(key)).bounds(x, y, 194, 20).build());
            add.apply(Button.builder(Component.translatable("screen.veiled.map_editor.discard_field"), ignored -> {
                fields.acceptServer(key); refresh.run();
            }).bounds(x + 200, y, 100, 20).build()).setTooltip(net.minecraft.client.gui.components.Tooltip.create(
                Component.translatable("screen.veiled.map_editor.discard_field_help", fieldName.apply(key))));
            y += 24;
        }
        Button saveDraft = add.apply(Button.builder(Component.translatable("screen.veiled.map_editor.save_draft"), button ->
            requestSave(new MapEditorAction.SaveDraft())).bounds(x, y, 147, 20).build());
        saveDraft.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.translatable("tooltip.veiled.map_editor.save_draft")));
        Button saveDraftExit = add.apply(Button.builder(Component.translatable("screen.veiled.map_editor.save_draft_exit"), button ->
            requestSave(new MapEditorAction.SaveDraftAndExit())).bounds(x + 153, y, 147, 20).build());
        saveDraftExit.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.translatable("tooltip.veiled.map_editor.save_draft_exit")));
        y += 26;
        Button save = add.apply(Button.builder(Component.translatable("screen.veiled.map_editor.save"), button ->
            requestSave(new MapEditorAction.Save())).bounds(x, y, 147, 20).build());
        save.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.translatable("tooltip.veiled.map_editor.save")));
        Button saveExit = add.apply(Button.builder(Component.translatable("screen.veiled.map_editor.save_exit"), button ->
            requestSave(new MapEditorAction.SaveAndExit())).bounds(x + 153, y, 147, 20).build());
        var progress = ClientMapEditorState.saveProgress();
        boolean recoveryRequired = progress != null && progress.finalization()
            == net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Finalization.RECOVERY_REQUIRED;
        boolean canSave = !view.saving() && !recoveryRequired && fields.canPublish() && fields.conflicts().isEmpty();
        saveDraft.active = saveDraftExit.active = save.active = saveExit.active = canSave;
        saveExit.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.translatable("tooltip.veiled.map_editor.save_exit")));
        y += 26;
        if (recoveryRequired) {
            var recover = add.apply(Button.builder(Component.translatable("screen.veiled.map_editor.recover_save"),
                button -> MapEditorTools.send(new MapEditorAction.RecoverSave())).bounds(x, y, 300, 20).build());
            recover.active = !view.saving();
            y += 26;
        }
        add.apply(Button.builder(Component.translatable("screen.veiled.map_editor.discard_exit"), button -> {
            if (view.dirty() || fields.hasPending()) confirmCancel();
            else MapEditorTools.send(new MapEditorAction.Exit());
        }).bounds(x, y, 300, 20).build());
        y += 26;
        var exit = add.apply(Button.builder(Component.translatable("screen.veiled.map_editor.leave"), ignored ->
            MapEditorTools.send(new MapEditorAction.Exit())).bounds(x, y, 300, 20).build());
        exit.active = !view.saving() && !view.dirty() && !fields.hasPending();
        y += 26;
        label.add(Component.translatable("screen.veiled.map_editor.editors", String.join(", ", view.editorNames())), x, y);
        if (view.saving()) label.add(Component.translatable("screen.veiled.map_editor.saving"), x, y + 14);
        if (view.saving()) for (var child : children.get())
            if (child instanceof net.minecraft.client.gui.components.AbstractWidget widget
                    && widget.getY() >= layout.content().top()) widget.active = false;
        return y + 40;
    }

    private void confirmCancel() {
        MapEditorView view = ClientMapEditorState.view();
        if (view == null) return;
        setScreen.accept(new net.minecraft.client.gui.screens.ConfirmScreen(confirmed -> {
            setScreen.accept(screen);
            MapEditorView current = ClientMapEditorState.view();
            if (confirmed && current != null && current.sessionId().equals(view.sessionId())) {
                MapEditorTools.send(new MapEditorAction.Cancel());
            }
        }, Component.translatable("screen.veiled.map_editor.cancel_title"),
            Component.translatable("screen.veiled.map_editor.cancel_message")));
    }

    private void requestSave(MapEditorAction action) {
        var view = ClientMapEditorState.view();
        if (view == null || view.saving()) return;
        if (!fields.canPublish()) {
            net.methanium.veiled.client.hud.ClientUiState.showError("map_editor_pending_fields",
                title, Component.translatable("screen.veiled.map_editor.apply_before_save", fields.pendingCount()), List.of());
            showPendingField.accept(fields.pendingFieldKeys().getFirst());
            return;
        }
        MapEditorTools.send(action);
    }

}
