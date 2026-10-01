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
    private record Choice(EditorTarget target, Component label, MapEditorRegionView region) {}
    private EditBox radius;
    private EditBox verticalTolerance;
    private EditBox playAreaRadius;
    private EditBox displayName;
    private EditBox gameSettingValue;
    private long revision;
    private int gameSettingIndex;
    private int scrollOffset;
    private int issueIndex;

    public MapEditorScreen() {
        super(Component.translatable("screen.veiled.map_editor.title"));
    }

    private List<Choice> choices() {
        MapEditorView view = ClientMapEditorState.view();
        if (view == null) return List.of();
        var values = new ArrayList<Choice>();
        values.add(new Choice(EditorTarget.daySpawn(), Component.translatable("screen.veiled.map_editor.day_spawn"), view.daySpawn()));
        values.add(new Choice(EditorTarget.meetingArea(), Component.translatable("screen.veiled.map_editor.meeting_area"), view.meetingArea()));
        for (var slot : view.slots()) {
            values.add(new Choice(new EditorTarget(EditorTargetKind.HOUSE, slot.index()),
                Component.translatable("screen.veiled.map_editor.house", slot.index()), slot.house()));
            values.add(new Choice(new EditorTarget(EditorTargetKind.SEAT, slot.index()),
                Component.translatable("screen.veiled.map_editor.seat", slot.index()), slot.seat()));
        }
        for (int index = 0; index < view.executionPositions().size(); index++) {
            values.add(new Choice(new EditorTarget(EditorTargetKind.EXECUTION, index),
                Component.translatable("screen.veiled.map_editor.execution", index), view.executionPositions().get(index)));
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
        int x = width / 2 - 150;
        int y = Math.max(24, height / 2 - 135) - scrollOffset;
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.select", selected.label()),
            button -> ClientMapEditorState.select(selected.target())).bounds(x, y, 300, 20).build());
        y += 26;
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.previous"), button -> cycle(-1))
            .bounds(x, y, 145, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.next"), button -> cycle(1))
            .bounds(x + 155, y, 145, 20).build());
        y += 26;
        displayName = new EditBox(font, x, y, 145, 20, Component.translatable("screen.veiled.map_editor.display_name"));
        displayName.setValue(view.displayName());
        addRenderableWidget(displayName);
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.set_display_name"), button ->
            MapEditorTools.send(new MapEditorAction.SetDisplayName(displayName.getValue()))).bounds(x + 155, y, 145, 20).build());
        y += 26;
        var settings = net.methanium.veiled.config.GameSettingKey.values();
        gameSettingIndex = Math.floorMod(gameSettingIndex, settings.length);
        var gameSetting = settings[gameSettingIndex];
        addRenderableWidget(Button.builder(Component.literal(gameSetting.id()), button -> {
            gameSettingIndex = (gameSettingIndex + 1) % settings.length;
            clearWidgets();
            init();
        }).bounds(x, y, 145, 20).build());
        gameSettingValue = new EditBox(font, x + 155, y, 145, 20, Component.translatable("screen.veiled.map_editor.game_default"));
        gameSettingValue.setMaxLength(256);
        gameSettingValue.setValue(view.gameDefaults().getOrDefault(gameSetting.id(), ""));
        addRenderableWidget(gameSettingValue);
        y += 26;
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.set_game_default"), button ->
            MapEditorTools.send(new MapEditorAction.SetGameDefault(gameSetting.id(), gameSettingValue.getValue())))
            .bounds(x, y, 300, 20).build());
        y += 26;
        radius = new EditBox(font, x, y, 145, 20, Component.translatable("screen.veiled.map_editor.radius"));
        radius.setValue(Double.toString(selected.region() == null ? 1.5 : selected.region().radius()));
        addRenderableWidget(radius);
        verticalTolerance = new EditBox(font, x + 155, y, 145, 20,
            Component.translatable("screen.veiled.map_editor.vertical_tolerance"));
        verticalTolerance.setValue(Double.toString(selected.region() == null ? 2.0 : selected.region().verticalTolerance()));
        addRenderableWidget(verticalTolerance);
        y += 26;
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.apply_radius"), button -> {
            Double value = parse(radius.getValue());
            if (value != null && value >= 0.1) MapEditorTools.send(new MapEditorAction.Resize(selected.target(), value));
        }).bounds(x, y, 145, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.apply_vertical_tolerance"), button -> {
            Double value = parse(verticalTolerance.getValue());
            if (value != null && value > 0) MapEditorTools.send(new MapEditorAction.SetVerticalTolerance(selected.target(), value));
        }).bounds(x + 155, y, 145, 20).build());
        y += 26;
        playAreaRadius = new EditBox(font, x, y, 145, 20, Component.translatable("screen.veiled.map_editor.play_area_radius"));
        playAreaRadius.setValue(Double.toString(view.playArea() == null ? 16 : view.playArea().radius()));
        addRenderableWidget(playAreaRadius);
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.set_play_area_radius"), button -> {
            Double value = parse(playAreaRadius.getValue());
            if (value != null && value >= 1) MapEditorTools.send(new MapEditorAction.SetPlayAreaRadius(value));
        }).bounds(x + 155, y, 145, 20).build());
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
            ? "screen.veiled.map_editor.pointing_on" : "screen.veiled.map_editor.pointing_off"), button -> {
            ClientMapEditorState.togglePointing();
            button.setMessage(Component.translatable(ClientMapEditorState.pointing()
                ? "screen.veiled.map_editor.pointing_on" : "screen.veiled.map_editor.pointing_off"));
        }).bounds(x, y, 145, 20).build());
        var issueCount = view.issues().size();
        var issueLabel = issueCount == 0 ? Component.translatable("screen.veiled.map_editor.no_issues")
            : Component.translatable("screen.veiled.map_editor.issue_count", Math.floorMod(issueIndex, issueCount) + 1, issueCount);
        var previousIssue = addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.previous_issue", issueLabel), button -> changeIssue(-1))
            .bounds(x + 155, y, 72, 20).build());
        previousIssue.active = issueCount > 0;
        var nextIssue = addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.next_issue", issueLabel), button -> changeIssue(1))
            .bounds(x + 228, y, 72, 20).build());
        nextIssue.active = issueCount > 0;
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
        y += 78;
        Button undo = addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.undo"), button ->
            MapEditorTools.send(new MapEditorAction.Undo())).bounds(x, y, 145, 20).build());
        undo.active = view.canUndo();
        Button redo = addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.redo"), button ->
            MapEditorTools.send(new MapEditorAction.Redo())).bounds(x + 155, y, 145, 20).build());
        redo.active = view.canRedo();
        y += 26;
        List<String> overlays = List.of("houses", "seats", "execution", "meeting", "play-area", "issues", "order", "pairing", "day");
        for (int i = 0; i < overlays.size(); i++) {
            String name = overlays.get(i);
            addRenderableWidget(Button.builder(Component.literal(name + (ClientMapEditorState.overlay(name) ? " on" : " off")), button -> {
                boolean enabled = !ClientMapEditorState.overlay(name);
                ClientMapEditorState.overlay(name, enabled);
                button.setMessage(Component.literal(name + (enabled ? " on" : " off")));
            }).bounds(x + i % 3 * 102, y + i / 3 * 23, 96, 20).build());
        }
        y += 72;
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.save"), button ->
            MapEditorTools.send(new MapEditorAction.Save())).bounds(x, y, 96, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.save_exit"), button ->
            MapEditorTools.send(new MapEditorAction.SaveAndExit())).bounds(x + 102, y, 96, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.cancel"), button ->
            MapEditorTools.send(new MapEditorAction.Cancel())).bounds(x + 204, y, 96, 20).build());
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
        int maxScroll = Math.max(0, 600 - height);
        int next = Math.clamp(scrollOffset - (int) Math.signum(vertical) * 24, 0, maxScroll);
        if (next == scrollOffset) return super.mouseScrolled(mouseX, mouseY, horizontal, vertical);
        scrollOffset = next;
        clearWidgets();
        init();
        return true;
    }

    private void cycle(int delta) {
        List<Choice> values = choices();
        if (values.isEmpty()) return;
        int current = 0;
        EditorTarget selected = ClientMapEditorState.selectedTarget();
        for (int i = 0; i < values.size(); i++) if (values.get(i).target().equals(selected)) { current = i; break; }
        ClientMapEditorState.select(values.get(Math.floorMod(current + delta, values.size())).target());
        clearWidgets();
        init();
    }

    private void changeIssue(int delta) {
        MapEditorView view = ClientMapEditorState.view();
        if (view == null || view.issues().isEmpty()) return;
        issueIndex = Math.floorMod(issueIndex + delta, view.issues().size());
        var target = view.issues().get(issueIndex).target();
        if (target != null) ClientMapEditorState.select(target);
        clearWidgets();
        init();
    }

    @Override public void tick() {
        if (ClientMapEditorState.view() == null) onClose();
        else if (ClientMapEditorState.view().viewRevision() != revision) { clearWidgets(); init(); }
    }

    @Override public boolean isPauseScreen() { return false; }

    @Override
    public void extractRenderState(net.minecraft.client.gui.GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        graphics.text(font, title, width / 2 - font.width(title) / 2, Math.max(10, height / 2 - 135), 0xFFFFFFFF, true);
    }
}
