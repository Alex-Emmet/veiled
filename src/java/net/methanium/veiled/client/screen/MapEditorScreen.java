package net.methanium.veiled.client.screen;

import java.util.ArrayList;
import java.util.List;

import net.methanium.veiled.client.ClientMapEditorState;
import net.methanium.veiled.client.MapEditorTools;
import net.methanium.veiled.map.EditorTarget;
import net.methanium.veiled.map.EditorTargetKind;
import net.methanium.veiled.map.MapEditorAction;
import net.methanium.veiled.network.view.MapEditorRegionView;
import net.methanium.veiled.network.view.MapEditorView;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class MapEditorScreen extends Screen {
    record Choice(EditorTarget target, Component label, MapEditorRegionView region) {}
    private final MapEditorFields fields = new MapEditorFields();
    private EditBox radius;
    private EditBox verticalTolerance;
    private EditBox playAreaRadius;
    private EditBox minimumY;
    private EditBox maximumY;
    private Button applyVertical;
    private EditBox displayName;
    private EditBox gameSettingValue;
    private long revision;
    private int gameSettingIndex;
    private final VerticalScrollState scroll = new VerticalScrollState();
    private int contentHeight;
    private int issueY;
    private Component selectedLabel;
    private Component radiusError;
    private Component toleranceError;
    private Component playAreaError;
    private Component settingError;
    private record FieldLabel(Component text, int x, int y) {}
    private final List<FieldLabel> labels = new ArrayList<>();
    private int issueIndex;

    public MapEditorScreen() {
        super(Component.translatable("screen.veiled.map_editor.title"));
    }

    List<Choice> choices() {
        MapEditorView view = ClientMapEditorState.view();
        if (view == null) return List.of();
        var values = new ArrayList<Choice>();
        values.add(new Choice(EditorTarget.daySpawn(), Component.translatable("screen.veiled.map_editor.day_spawn"), view.daySpawn()));
        values.add(new Choice(EditorTarget.meetingArea(), Component.translatable("screen.veiled.map_editor.meeting_area"), view.meetingArea()));
        for (var slot : view.slots()) {
            values.add(new Choice(new EditorTarget(EditorTargetKind.HOUSE, slot.index()),
                Component.translatable("screen.veiled.map_editor.house", slot.index() + 1), slot.house()));
            values.add(new Choice(new EditorTarget(EditorTargetKind.SEAT, slot.index()),
                Component.translatable("screen.veiled.map_editor.seat", slot.index() + 1), slot.seat()));
        }
        for (int index = 0; index < view.executionPositions().size(); index++) {
            values.add(new Choice(new EditorTarget(EditorTargetKind.EXECUTION, index),
                Component.translatable("screen.veiled.map_editor.execution", index + 1), view.executionPositions().get(index)));
        }
        return List.copyOf(values);
    }

    @Override
    protected void init() {
        MapEditorView view = ClientMapEditorState.view();
        List<Choice> choices = choices();
        if (view == null || choices.isEmpty()) { onClose(); return; }
        revision = view.viewRevision();
        int index = 0;
        EditorTarget selectedTarget = ClientMapEditorState.selectedTarget();
        for (int i = 0; i < choices.size(); i++) {
            if (choices.get(i).target().equals(selectedTarget)) { index = i; break; }
        }
        Choice selected = choices.get(index);
        ClientMapEditorState.select(selected.target());
        selectedLabel = Component.translatable("screen.veiled.map_editor.editing", selected.label());
        labels.clear();
        fields.begin();
        int x = width / 2 - 150;
        int y = 36 - scroll.offset();
        y += 26;
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.previous"), button -> cycle(-1))
            .bounds(x, y, 145, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.next"), button -> cycle(1))
            .bounds(x + 155, y, 145, 20).build());
        y += 26;
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.select_marker"), button ->
            minecraft.gui.setScreen(new MapEditorMarkerScreen(this))).bounds(x, y, 300, 20).build());
        y += 26;
        Button inspectAcoustic = addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.inspect_acoustic"), button ->
            MapEditorTools.send(new MapEditorAction.InspectAcoustic())).bounds(x, y, 300, 20).build());
        inspectAcoustic.setTooltip(net.minecraft.client.gui.components.Tooltip.create(
            Component.translatable("tooltip.veiled.map_editor.inspect_acoustic")));
        y += 26;
        labels.add(new FieldLabel(Component.translatable("screen.veiled.map_editor.display_name"), x, y));
        y += 12;
        displayName = new EditBox(font, x, y, 145, 20, Component.translatable("screen.veiled.map_editor.display_name"));
        displayName.setMaxLength(256);
        fields.bind("name", displayName, view.displayName());
        addRenderableWidget(displayName);
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.set_display_name"), button ->
            MapEditorTools.send(new MapEditorAction.SetDisplayName(displayName.getValue()))).bounds(x + 155, y, 145, 20).build());
        y += 26;
        var settings = net.methanium.veiled.config.GameSettingCatalog.all();
        gameSettingIndex = Math.floorMod(gameSettingIndex, settings.size());
        var gameSetting = settings.get(gameSettingIndex);
        addRenderableWidget(Button.builder(Component.literal("‹"), button -> changeSetting(-1))
            .bounds(x, y, 24, 20).build()).setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.translatable("gui.veiled.previous")));
        addRenderableWidget(Button.builder(Component.literal("›"), button -> changeSetting(1))
            .bounds(x + 276, y, 24, 20).build()).setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.translatable("gui.veiled.next")));
        labels.add(new FieldLabel(Component.translatable(GameSettingText.labelKey(gameSetting)), x + 30, y + 6));
        y += 26;
        labels.add(new FieldLabel(Component.translatable("screen.veiled.map_editor.game_default"), x, y));
        y += 12;
        gameSettingValue = new EditBox(font, x, y, 300, 20, Component.translatable("screen.veiled.map_editor.game_default"));
        gameSettingValue.setMaxLength(256);
        fields.bind("setting:" + gameSetting.id(), gameSettingValue, view.gameDefaults().getOrDefault(gameSetting.id(), ""));
        addRenderableWidget(gameSettingValue);
        GameSettingText.tooltip(gameSetting).ifPresent(component -> gameSettingValue.setTooltip(
            net.minecraft.client.gui.components.Tooltip.create(component)));
        y += 26;
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.set_game_default"), button -> {
            try {
                Object value = gameSetting.parse(gameSettingValue.getValue());
                if (value instanceof Double number && !Double.isFinite(number)) throw new IllegalArgumentException();
                settingError = null;
                MapEditorTools.send(new MapEditorAction.SetGameDefault(gameSetting.id(), gameSettingValue.getValue()));
            } catch (RuntimeException ignored) {
                settingError = Component.translatable("screen.veiled.game_settings.invalid_value");
            }
        })
            .bounds(x, y, 300, 20).build());
        y += 26 + errorHeight("screen.veiled.game_settings.invalid_value", 300);
        labels.add(new FieldLabel(Component.translatable("screen.veiled.map_editor.radius"), x, y));
        labels.add(new FieldLabel(Component.translatable("screen.veiled.map_editor.vertical_tolerance"), x + 155, y));
        y += 12;
        radius = new EditBox(font, x, y, 145, 20, Component.translatable("screen.veiled.map_editor.radius"));
        fields.bind("radius:" + selected.target(), radius, Double.toString(selected.region() == null ? 1.5 : selected.region().radius()));
        addRenderableWidget(radius);
        verticalTolerance = new EditBox(font, x + 155, y, 145, 20,
            Component.translatable("screen.veiled.map_editor.vertical_tolerance"));
        fields.bind("tolerance:" + selected.target(), verticalTolerance, Double.toString(selected.region() == null
            ? net.methanium.veiled.map.PositionRegion.DEFAULT_VERTICAL_TOLERANCE : selected.region().verticalTolerance()));
        addRenderableWidget(verticalTolerance);
        y += 26;
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.apply_radius"), button -> {
            Double value = parse(radius.getValue());
            radiusError = value == null || value < 0.1 ? Component.translatable("screen.veiled.map_editor.radius_invalid") : null;
            if (radiusError == null) MapEditorTools.send(new MapEditorAction.Resize(selected.target(), value));
        }).bounds(x, y, 145, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.apply_vertical_tolerance"), button -> {
            Double value = parse(verticalTolerance.getValue());
            toleranceError = value == null || value <= 0 ? Component.translatable("screen.veiled.map_editor.vertical_tolerance_invalid") : null;
            if (toleranceError == null) MapEditorTools.send(new MapEditorAction.SetVerticalTolerance(selected.target(), value));
        }).bounds(x + 155, y, 145, 20).build());
        y += 26 + Math.max(errorHeight("screen.veiled.map_editor.radius_invalid", 145),
            errorHeight("screen.veiled.map_editor.vertical_tolerance_invalid", 145));
        labels.add(new FieldLabel(Component.translatable("screen.veiled.map_editor.play_area_radius"), x, y));
        y += 12;
        playAreaRadius = new EditBox(font, x, y, 145, 20, Component.translatable("screen.veiled.map_editor.play_area_radius"));
        fields.bind("area", playAreaRadius, Double.toString(view.playArea() == null ? 16 : view.playArea().radius()));
        addRenderableWidget(playAreaRadius);
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.set_play_area_radius"), button -> {
            Double value = parse(playAreaRadius.getValue());
            playAreaError = value == null || value < 0.1 ? Component.translatable("screen.veiled.map_editor.play_area_radius_invalid") : null;
            if (playAreaError == null) MapEditorTools.send(new MapEditorAction.SetPlayAreaRadius(value));
        }).bounds(x + 155, y, 145, 20).build());
        y += 26 + errorHeight("screen.veiled.map_editor.play_area_radius_invalid", 300);
        labels.add(new FieldLabel(Component.translatable("screen.veiled.map_editor.minimum_y"), x, y));
        labels.add(new FieldLabel(Component.translatable("screen.veiled.map_editor.maximum_y"), x + 155, y));
        y += 12;
        minimumY = new EditBox(font, x, y, 145, 20, Component.translatable("screen.veiled.map_editor.minimum_y"));
        maximumY = new EditBox(font, x + 155, y, 145, 20, Component.translatable("screen.veiled.map_editor.maximum_y"));
        fields.bind("minY", minimumY, Integer.toString(view.verticalBounds() == null ? -10 : view.verticalBounds().minY()));
        fields.bind("maxY", maximumY, Integer.toString(view.verticalBounds() == null ? 10 : view.verticalBounds().maxY()));
        addRenderableWidget(minimumY);
        addRenderableWidget(maximumY);
        y += 26;
        applyVertical = addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.apply_vertical_bounds"), button -> {
            if (validVerticalBounds()) MapEditorTools.send(new MapEditorAction.SetVerticalBounds(
                Integer.parseInt(minimumY.getValue()), Integer.parseInt(maximumY.getValue())));
        }).bounds(x, y, 300, 20).build());
        applyVertical.active = validVerticalBounds();
        y += 26;
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.set_play_area_center"), button ->
            MapEditorTools.send(new MapEditorAction.SetPlayAreaCenter())).bounds(x, y, 145, 20).build());
        y += 26;
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.place"), button ->
            MapEditorTools.send(new MapEditorAction.Place(selected.target()))).bounds(x, y, 145, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.clear"), button ->
            MapEditorTools.send(new MapEditorAction.Clear(selected.target()))).bounds(x + 155, y, 145, 20).build());
        y += 26;
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.teleport"), button -> {
            MapEditorTools.send(new MapEditorAction.Goto(selected.target()));
            onClose();
        }).bounds(x, y, 145, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.rotate"), button -> {
            if (minecraft.player != null) MapEditorTools.send(new MapEditorAction.Rotate(selected.target(),
                minecraft.player.getYRot(), minecraft.player.getXRot()));
        }).bounds(x + 155, y, 145, 20).build());
        y += 26;
        addRenderableWidget(Button.builder(Component.translatable(ClientMapEditorState.pointing()
            ? "screen.veiled.map_editor.disable_pointing" : "screen.veiled.map_editor.enable_pointing"), button -> {
            ClientMapEditorState.togglePointing();
            button.setMessage(Component.translatable(ClientMapEditorState.pointing()
                ? "screen.veiled.map_editor.disable_pointing" : "screen.veiled.map_editor.enable_pointing"));
        }).bounds(x, y, 145, 20).build());
        var issueCount = view.issues().size();
        issueY = y;
        var previousIssue = addRenderableWidget(Button.builder(Component.literal("‹"), button -> changeIssue(-1))
            .bounds(x + 155, y, 32, 20).build());
        previousIssue.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.translatable("gui.veiled.previous")));
        previousIssue.active = issueCount > 0;
        var nextIssue = addRenderableWidget(Button.builder(Component.literal("›"), button -> changeIssue(1))
            .bounds(x + 268, y, 32, 20).build());
        nextIssue.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.translatable("gui.veiled.next")));
        nextIssue.active = issueCount > 0;
        if (issueCount > 0) y += font.split(net.methanium.veiled.client.MapEditorIssueText.message(
            view.issues().get(Math.floorMod(issueIndex, issueCount))), 300).size() * font.lineHeight + 8;
        var structural = new ArrayList<Button>();
        structural.add(addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.add_slot"), button ->
            MapEditorTools.send(new MapEditorAction.AddSlot())).bounds(x, y + 26, 72, 20).build()));
        structural.add(addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.remove_slot"), button -> {
            EditorTarget target = ClientMapEditorState.selectedTarget();
            if (target != null && (target.kind() == EditorTargetKind.HOUSE || target.kind() == EditorTargetKind.SEAT)) {
                MapEditorTools.send(new MapEditorAction.RemoveSlot(target.index()));
            }
        }).bounds(x + 76, y + 26, 72, 20).build()));
        structural.add(addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.add_execution"), button ->
            MapEditorTools.send(new MapEditorAction.AddExecution(1.5))).bounds(x + 152, y + 26, 72, 20).build()));
        structural.add(addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.remove_execution"), button -> {
            EditorTarget target = ClientMapEditorState.selectedTarget();
            if (target != null && target.kind() == EditorTargetKind.EXECUTION) {
                MapEditorTools.send(new MapEditorAction.RemoveExecution(target.index()));
            }
        }).bounds(x + 228, y + 26, 72, 20).build()));
        structural.get(1).active = selected.target().kind() == EditorTargetKind.HOUSE || selected.target().kind() == EditorTargetKind.SEAT;
        structural.get(3).active = selected.target().kind() == EditorTargetKind.EXECUTION;
        var slotOrder = new ArrayList<Button>();
        int slotIndex = selected.target().kind() == EditorTargetKind.HOUSE || selected.target().kind() == EditorTargetKind.SEAT
            ? selected.target().index() : -1;
        slotOrder.add(addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.insert_slot"), button -> {
            if (slotIndex >= 0) MapEditorTools.send(new MapEditorAction.InsertSlot(slotIndex));
        }).bounds(x, y + 52, 72, 20).build()));
        slotOrder.getFirst().setTooltip(net.minecraft.client.gui.components.Tooltip.create(
            Component.translatable("tooltip.veiled.map_editor.insert_slot")));
        slotOrder.add(addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.move_slot_left"), button -> {
            if (slotIndex > 0) MapEditorTools.send(new MapEditorAction.MoveSlot(slotIndex, slotIndex - 1));
        }).bounds(x + 76, y + 52, 72, 20).build()));
        slotOrder.add(addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.move_slot_right"), button -> {
            if (slotIndex >= 0 && slotIndex + 1 < view.slots().size()) {
                MapEditorTools.send(new MapEditorAction.MoveSlot(slotIndex, slotIndex + 1));
            }
        }).bounds(x + 152, y + 52, 72, 20).build()));
        slotOrder.add(addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.swap_slot_left"), button -> {
            if (slotIndex > 0) MapEditorTools.send(new MapEditorAction.SwapSlots(slotIndex - 1, slotIndex));
        }).bounds(x + 228, y + 52, 72, 20).build()));
        for (Button button : slotOrder) button.active = slotIndex >= 0;
        if (slotIndex <= 0) { slotOrder.get(1).active = false; slotOrder.get(3).active = false; }
        if (slotIndex >= view.slots().size() - 1) slotOrder.get(2).active = false;
        slotOrder.get(1).setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.translatable("tooltip.veiled.map_editor.move_slot_left")));
        slotOrder.get(2).setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.translatable("tooltip.veiled.map_editor.move_slot_right")));
        slotOrder.get(3).setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.translatable("tooltip.veiled.map_editor.swap_slot_left")));
        y += 78;
        Button undo = addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.undo"), button ->
            MapEditorTools.send(new MapEditorAction.Undo())).bounds(x, y, 145, 20).build());
        undo.active = view.canUndo();
        undo.setTooltip(net.minecraft.client.gui.components.Tooltip.create(
            Component.translatable("tooltip.veiled.map_editor.undo_author", view.undoAuthor())));
        Button redo = addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.redo"), button ->
            MapEditorTools.send(new MapEditorAction.Redo())).bounds(x + 155, y, 145, 20).build());
        redo.active = view.canRedo();
        y += 26;
        List<String> overlays = List.of("houses", "seats", "execution", "meeting", "play-area", "issues", "order", "pairing", "day");
        for (int i = 0; i < overlays.size(); i++) {
            String name = overlays.get(i);
            addRenderableWidget(Button.builder(overlayLabel(name, ClientMapEditorState.overlay(name)), button -> {
                boolean enabled = !ClientMapEditorState.overlay(name);
                ClientMapEditorState.overlay(name, enabled);
                button.setMessage(overlayLabel(name, enabled));
            }).bounds(x + i % 3 * 102, y + i / 3 * 23, 96, 20).build());
        }
        y += 72;
        Button saveDraft = addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.save_draft"), button ->
            MapEditorTools.send(new MapEditorAction.SaveDraft())).bounds(x, y, 147, 20).build());
        saveDraft.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.translatable("tooltip.veiled.map_editor.save_draft")));
        Button saveDraftExit = addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.save_draft_exit"), button ->
            MapEditorTools.send(new MapEditorAction.SaveDraftAndExit())).bounds(x + 153, y, 147, 20).build());
        saveDraftExit.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.translatable("tooltip.veiled.map_editor.save_draft_exit")));
        y += 26;
        Button save = addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.save"), button ->
            MapEditorTools.send(new MapEditorAction.Save())).bounds(x, y, 96, 20).build());
        save.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.translatable("tooltip.veiled.map_editor.save")));
        Button saveExit = addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.save_exit"), button ->
            MapEditorTools.send(new MapEditorAction.SaveAndExit())).bounds(x + 102, y, 96, 20).build());
        saveExit.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.translatable("tooltip.veiled.map_editor.save_exit")));
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.exit"), button -> {
            if (view.dirty()) confirmCancel();
            else MapEditorTools.send(new MapEditorAction.Exit());
        }).bounds(x + 204, y, 96, 20).build());
        y += 26;
        labels.add(new FieldLabel(Component.translatable("screen.veiled.map_editor.editors", String.join(", ", view.editorNames())), x, y));
        if (view.saving()) labels.add(new FieldLabel(Component.translatable("screen.veiled.map_editor.saving"), x, y + 14));
        contentHeight = y + 40 + scroll.offset() - 36;
        if (view.saving()) for (var child : children())
            if (child instanceof net.minecraft.client.gui.components.AbstractWidget widget) widget.active = false;
        int offset = scroll.offset();
        scroll.clamp(contentHeight, Math.max(0, height - 48));
        if (scroll.offset() != offset) { clearWidgets(); init(); return; }
        for (var child : children()) if (child instanceof net.minecraft.client.gui.components.AbstractWidget widget)
            widget.visible = widget.getY() >= 32 && widget.getY() + widget.getHeight() <= height - 12;
        EditBox focused = fields.focusedBox();
        if (focused != null && focused.visible) setFocused(focused);
    }

    private void confirmCancel() {
        MapEditorView view = ClientMapEditorState.view();
        if (view == null) return;
        minecraft.gui.setScreen(new net.minecraft.client.gui.screens.ConfirmScreen(confirmed -> {
            minecraft.gui.setScreen(this);
            MapEditorView current = ClientMapEditorState.view();
            if (confirmed && current != null && current.sessionId().equals(view.sessionId())) {
                MapEditorTools.send(new MapEditorAction.Cancel());
            }
        }, Component.translatable("screen.veiled.map_editor.cancel_title"),
            Component.translatable("screen.veiled.map_editor.cancel_message")));
    }

    private void refresh() {
        fields.rememberFocus(getFocused());
        clearWidgets();
        init();
    }

    private int errorHeight(String key, int maximumWidth) {
        return font.split(Component.translatable(key), maximumWidth).size() * font.lineHeight + 8;
    }

    private static Component overlayLabel(String id, boolean enabled) {
        return Component.translatable("screen.veiled.map_editor.overlay." + id.replace('-', '_') + "." + (enabled ? "hide" : "show"));
    }

    private void changeSetting(int delta) {
        gameSettingIndex = Math.floorMod(gameSettingIndex + delta, net.methanium.veiled.config.GameSettingCatalog.all().size());
        settingError = null;
        refresh();
    }

    private static Double parse(String value) {
        try {
            double parsed = Double.parseDouble(value);
            return Double.isFinite(parsed) ? parsed : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        if (!scroll.scroll(vertical, contentHeight, Math.max(0, height - 48)))
            return super.mouseScrolled(mouseX, mouseY, horizontal, vertical);
        refresh();
        return true;
    }

    private void cycle(int delta) {
        List<Choice> values = choices();
        if (values.isEmpty()) return;
        int current = 0;
        EditorTarget selected = ClientMapEditorState.selectedTarget();
        for (int i = 0; i < values.size(); i++) if (values.get(i).target().equals(selected)) { current = i; break; }
        ClientMapEditorState.select(values.get(Math.floorMod(current + delta, values.size())).target());
        radiusError = null; toleranceError = null;
        refresh();
    }

    private void changeIssue(int delta) {
        MapEditorView view = ClientMapEditorState.view();
        if (view == null || view.issues().isEmpty()) return;
        issueIndex = Math.floorMod(issueIndex + delta, view.issues().size());
        var target = view.issues().get(issueIndex).target();
        if (target != null) ClientMapEditorState.select(target);
        radiusError = null; toleranceError = null;
        refresh();
    }

    @Override public void tick() {
        if (ClientMapEditorState.view() == null) onClose();
        else if (ClientMapEditorState.view().viewRevision() != revision) refresh();
        if (applyVertical != null) applyVertical.active = validVerticalBounds();
    }

    private boolean validVerticalBounds() {
        try {
            int min = Integer.parseInt(minimumY.getValue());
            int max = Integer.parseInt(maximumY.getValue());
            return min <= max && (minecraft.level == null || min >= minecraft.level.getMinY() && max <= minecraft.level.getMaxY());
        } catch (NumberFormatException invalid) {
            return false;
        }
    }

    @Override public boolean isPauseScreen() { return false; }

    @Override
    public boolean mouseClicked(net.minecraft.client.input.MouseButtonEvent event, boolean doubleClick) {
        if (event.y() < 32 || event.y() >= height - 12) return false;
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public void extractRenderState(net.minecraft.client.gui.GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        graphics.enableScissor(0, 32, width, height - 12);
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        int x = width / 2 - 150;
        if (selectedLabel != null) graphics.text(font, selectedLabel, x, 36 - scroll.offset(), 0xFFFFFFFF, false);
        for (var label : labels) drawFieldLabel(graphics, label.text(), label.x(), label.y());
        drawError(graphics, radiusError, x, radius == null ? 0 : radius.getY() + 52, 145);
        drawError(graphics, toleranceError, x + 155, verticalTolerance == null ? 0 : verticalTolerance.getY() + 52, 145);
        drawError(graphics, playAreaError, x, playAreaRadius == null ? 0 : playAreaRadius.getY() + 24, 300);
        drawError(graphics, settingError, x, gameSettingValue == null ? 0 : gameSettingValue.getY() + 52, 300);
        var view = ClientMapEditorState.view();
        if (view != null) {
            int count = view.issues().size();
            Component label = count == 0 ? Component.translatable("screen.veiled.map_editor.no_issues")
                : Component.translatable("screen.veiled.map_editor.issue_count", Math.floorMod(issueIndex, count) + 1, count);
            graphics.text(font, label, x + 193, issueY + 6, 0xFFFFFFFF, false);
            if (count > 0) RoleBookTextRenderer.drawWrapped(graphics, font,
                net.methanium.veiled.client.MapEditorIssueText.message(view.issues().get(Math.floorMod(issueIndex, count))), x, issueY + 26, 300);
        }
        graphics.disableScissor();
        VeiledScreenText.title(graphics, font, title, width);
    }

    private void drawFieldLabel(net.minecraft.client.gui.GuiGraphicsExtractor graphics, Component label, int x, int y) {
        graphics.text(font, label, x, y, 0xFFAAAAAA, false);
    }

    private void drawError(net.minecraft.client.gui.GuiGraphicsExtractor graphics, Component error, int x, int y, int maximumWidth) {
        if (error != null) RoleBookTextRenderer.drawWrapped(graphics, font,
            error.copy().withStyle(net.minecraft.ChatFormatting.RED), x, y, maximumWidth);
    }
}
