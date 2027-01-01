package net.methanium.veiled.client.screen.cartography.editor;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.client.editor.*;

import java.util.List;
import net.methanium.veiled.client.editor.ClientMapEditorState;
import net.methanium.veiled.client.editor.MapEditorTools;
import net.methanium.veiled.map.authoring.target.EditorTarget;
import net.methanium.veiled.map.authoring.target.EditorTargetKind;
import net.methanium.veiled.map.authoring.MapEditorAction;
import net.methanium.veiled.network.view.cartography.MapEditorView;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;

final class MapEditorReviewPanel {
    interface Label { void add(Component text, int x, int y); }
    private final net.minecraft.client.gui.Font font;
    private final java.util.function.Function<Button, Button> add;
    private final Label label;
    private final java.util.function.Supplier<List<MapEditorScreen.Choice>> choices;
    private final java.util.function.Consumer<net.methanium.veiled.network.view.cartography.MapEditorIssueView> focusIssue;
    private final java.util.function.BiConsumer<EditorTarget, Boolean> confirmRemoval;
    private final Runnable refresh, close;
    private final java.util.function.Consumer<net.minecraft.client.gui.components.EditBox> addSearch;
    private final java.util.function.BiConsumer<String, Integer> searchChanged;

    MapEditorReviewPanel(net.minecraft.client.gui.Font font, java.util.function.Function<Button, Button> add, Label label,
            java.util.function.Supplier<List<MapEditorScreen.Choice>> choices,
            java.util.function.Consumer<net.methanium.veiled.network.view.cartography.MapEditorIssueView> focusIssue,
            java.util.function.BiConsumer<EditorTarget, Boolean> confirmRemoval, Runnable refresh, Runnable close,
            java.util.function.Consumer<net.minecraft.client.gui.components.EditBox> addSearch,
            java.util.function.BiConsumer<String, Integer> searchChanged) {
        this.font = font; this.add = add; this.label = label; this.choices = choices;
        this.focusIssue = focusIssue; this.confirmRemoval = confirmRemoval; this.refresh = refresh; this.close = close;
        this.addSearch = addSearch; this.searchChanged = searchChanged;
    }

    int buildValidationTab(MapEditorView view, int x, int y) {
        var worklist = ClientMapEditorState.validation();
        var search = new net.minecraft.client.gui.components.EditBox(font, x, y, 300, 20,
            Component.translatable("screen.veiled.map_editor.validation_search"));
        search.setMaxLength(120); search.setValue(worklist.query());
        search.setResponder(value -> searchChanged.accept(value, search.getCursorPosition()));
        addSearch.accept(search);
        y += 24;
        var categories = List.of("acoustics", "navigation", "cartography", "world", "geometry", "definition");
        add.apply(Button.builder(Component.translatable(worklist.severity() == null ? "screen.veiled.map_editor.validation_all"
            : "screen.veiled.map_editor.issue_severity." + worklist.severity().name().toLowerCase(java.util.Locale.ROOT)), ignored -> {
                worklist.cycleSeverity(); worklist.requestPage(view, 0); refresh.run();
            }).bounds(x, y, 147, 20).build());
        add.apply(Button.builder(Component.translatable(worklist.category() == null ? "screen.veiled.map_editor.validation_all"
            : "screen.veiled.map_editor.issue_category." + worklist.category()), ignored -> {
                worklist.cycleCategory(categories); worklist.requestPage(view, 0); refresh.run();
            }).bounds(x + 153, y, 147, 20).build());
        y += 24;
        add.apply(Button.builder(Component.translatable(worklist.technicalDetails() ? "screen.veiled.map_editor.hide_technical" : "screen.veiled.map_editor.show_technical"), ignored -> {
            worklist.toggleTechnicalDetails(); refresh.run();
        }).bounds(x, y, 300, 20).build());
        y += 24;
        var evidence = view.evidence();
        if (evidence.total() > 256) {
            var previous = add.apply(Button.builder(Component.translatable("screen.veiled.map_editor.previous_page"), ignored ->
                worklist.requestPage(view, Math.max(0, evidence.offset() - 256)))
                .bounds(x, y, 145, 20).build());
            previous.active = evidence.offset() > 0;
            var next = add.apply(Button.builder(Component.translatable("screen.veiled.map_editor.next_page"), ignored ->
                worklist.requestPage(view, evidence.offset() + 256))
                .bounds(x + 155, y, 145, 20).build());
            next.active = evidence.offset() + view.issues().size() < evidence.total();
            y += 24;
            label.add(Component.translatable("screen.veiled.map_editor.validation_page", evidence.offset() + 1,
                evidence.offset() + view.issues().size(), evidence.total(), evidence.errors(), evidence.warnings()), x, y);
            y += 18;
        }
        var issues = view.issues();
        worklist.beginRows();
        label.add(Component.translatable("screen.veiled.map_editor.validation_count", issues.size(), view.issues().size()), x, y);
        y += 18;
        if (worklist.hasSelection() && worklist.state(view) != net.methanium.veiled.client.editor.validation.EditorValidationWorklist.State.REPORTED) {
            var retained = worklist.selected(view);
            var state = Component.translatable("screen.veiled.map_editor.validation_state." + worklist.state(view).name().toLowerCase(java.util.Locale.ROOT));
            label.add(state, x, y); y += font.split(state, 300).size() * font.lineHeight + 5;
            if (retained != null) {
                var message = net.methanium.veiled.client.editor.MapEditorIssueText.message(retained);
                label.add(message, x, y); y += font.split(message, 300).size() * font.lineHeight + 5;
            }
        }
        if (issues.isEmpty()) {
            label.add(Component.translatable(view.issues().isEmpty() && worklist.query().isEmpty() && worklist.severity() == null && worklist.category() == null ? "screen.veiled.map_editor.validation_no_reported"
                : "screen.veiled.map_editor.validation_no_matches"), x, y);
            return y + 20;
        }
        String category = null;
        for (var issue : issues) {
            worklist.row(view, issue, y);
            if (!issue.category().equals(category)) {
                category = issue.category();
                var heading = Component.translatable("screen.veiled.map_editor.issue_category",
                    Component.translatable("screen.veiled.map_editor.issue_category." + category));
                label.add(heading, x, y);
                y += font.split(heading, 300).size() * font.lineHeight + 5;
            }
            var description = Component.translatable("screen.veiled.map_editor.issue_severity."
                + issue.severity().name().toLowerCase(java.util.Locale.ROOT)).append(": ")
                .append(net.methanium.veiled.client.editor.MapEditorIssueText.message(issue));
            label.add(description, x, y);
            y += font.split(description, 300).size() * font.lineHeight + 5;
            var location = issue.target() != null ? net.methanium.veiled.client.editor.MapEditorTargetText.label(issue.target())
                : Component.translatable("screen.veiled.map_editor.issue_category." + issue.category());
            label.add(location, x, y);
            y += font.split(location, 300).size() * font.lineHeight + 4;
            if (worklist.technicalDetails()) {
                var details = Component.literal(issue.code() + " | " + issue.path());
                label.add(details, x, y); y += font.split(details, 300).size() * font.lineHeight + 4;
            }
            String action = issue.pathSubject() instanceof net.methanium.veiled.map.validation.PathIssueSubject.Binding ? "path_binding.title"
                : issue.path().startsWith("gameDefaults.") ? "edit_setting"
                : issue.category().equals("cartography") && issue.cartography() != null ? "open_cartography"
                : issue.location() != null ? "highlight_position"
                : issue.target() != null || net.methanium.veiled.map.spatial.SpatialEditorTarget.fromPath(issue.path()) != null ? "open_location" : "inspect_definition";
            add.apply(Button.builder(Component.translatable("screen.veiled.map_editor." + action), ignored -> focusIssue.accept(issue))
                .bounds(x, y, 145, 20).build());
            boolean placed = issue.target() == null ? issue.location() != null
                : choices.get().stream().anyMatch(choice -> choice.target().equals(issue.target()) && choice.region() != null);
            if (placed) {
                add.apply(Button.builder(Component.translatable("screen.veiled.map_editor.teleport"), ignored -> {
                    if (issue.target() == null) ClientMapEditorState.focusIssue(issue);
                    MapEditorTools.send(new MapEditorAction.GotoIssue(issue.code(), issue.path(), issue.target(), issue.location()));
                    close.run();
                }).bounds(x + 155, y, 145, 20).build());
            }
            y += 28;
        }
        return y;
    }

    int buildOrderingTab(MapEditorView view, int x, int y) {
        for (var slot : view.slots()) {
            int index = slot.index();
            var target = new EditorTarget(EditorTargetKind.HOUSE, index);
            var label = Component.translatable("screen.veiled.map_editor.slot_pair", index + 1);
            add.apply(Button.builder(label, ignored -> { ClientMapEditorState.select(target); refresh.run(); })
                .bounds(x, y, 300, 20).build());
            y += 24;
            var up = add.apply(Button.builder(Component.translatable("screen.veiled.map_editor.move_up"),
                ignored -> moveSlot(index, -1)).bounds(x, y, 72, 20).build());
            up.active = index > 0;
            var down = add.apply(Button.builder(Component.translatable("screen.veiled.map_editor.move_down"),
                ignored -> moveSlot(index, 1)).bounds(x + 76, y, 72, 20).build());
            down.active = index + 1 < view.slots().size();
            add.apply(Button.builder(Component.translatable("screen.veiled.map_editor.insert_slot"),
                ignored -> MapEditorTools.send(new MapEditorAction.InsertSlot(index))).bounds(x + 152, y, 72, 20).build());
            add.apply(Button.builder(Component.translatable("screen.veiled.map_editor.remove_slot"),
                ignored -> confirmRemoval.accept(target, false)).bounds(x + 228, y, 72, 20).build());
            y += 30;
        }
        add.apply(Button.builder(Component.translatable("screen.veiled.map_editor.add_slot"), ignored ->
            MapEditorTools.send(new MapEditorAction.AddSlot())).bounds(x, y, 300, 20).build());
        y += 28;
        for (int index = 0; index < view.executionPositions().size(); index++) {
            var target = new EditorTarget(EditorTargetKind.EXECUTION, index);
            label.add(Component.translatable("screen.veiled.map_editor.execution", index + 1), x, y + 5);
            add.apply(Button.builder(Component.translatable("screen.veiled.map_editor.remove_execution"), ignored ->
                confirmRemoval.accept(target, true)).bounds(x + 155, y, 145, 20).build());
            y += 26;
        }
        add.apply(Button.builder(Component.translatable("screen.veiled.map_editor.add_execution"), ignored ->
            MapEditorTools.send(new MapEditorAction.AddExecution(1.5))).bounds(x, y, 300, 20).build());
        y += 26;
        return y;
    }

    private void moveSlot(int index, int delta) {
        var view = ClientMapEditorState.view();
        if (view == null || index + delta < 0 || index + delta >= view.slots().size()) return;
        // Clear the numerical target until the server publishes the new paired order.
        ClientMapEditorState.select(EditorTarget.daySpawn());
        MapEditorTools.send(new MapEditorAction.MoveSlot(index, index + delta));
    }

    int buildOverlays(int x, int y) {
        label.add(Component.translatable("screen.veiled.map_editor.overlays"), x, y);
        y += 16;
        List<String> overlays = List.of("houses", "seats", "execution", "meeting", "play-area", "issues", "order", "pairing", "day");
        for (int i = 0; i < overlays.size(); i++) {
            String name = overlays.get(i);
            add.apply(Button.builder(overlayLabel(name, ClientMapEditorState.overlay(name)), button -> {
                boolean enabled = !ClientMapEditorState.overlay(name);
                ClientMapEditorState.overlay(name, enabled);
                button.setMessage(overlayLabel(name, enabled));
            }).bounds(x + i % 2 * 153, y + i / 2 * 23, 147, 20).build())
                .setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.translatable(
                    "screen.veiled.map_editor.overlay_help." + name.replace('-', '_'))));
        }
        y += 5 * 23;
        return y;
    }

    private static Component overlayLabel(String id, boolean enabled) {
        return Component.literal(enabled ? "[x] " : "[ ] ")
            .append(Component.translatable("screen.veiled.map_editor.overlay_name." + id.replace('-', '_')));
    }

}
