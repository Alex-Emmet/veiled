package net.methanium.veiled.client.screen;

import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.client.ClientMapEditorState;
import net.methanium.veiled.network.view.MapEditorRegionView;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class MapEditorScreen extends Screen {
    private record Choice(String command, String path, MapEditorRegionView region) {}
    private int choice;
    private EditBox radius;
    private long revision;

    public MapEditorScreen() {
        super(Component.literal("Map editor tools"));
        var view = ClientMapEditorState.view();
        var choices = choices();
        if (view != null) for (int i = 0; i < choices.size(); i++) {
            if (choices.get(i).path().equals(view.selectedMarker())) choice = i;
        }
    }

    private List<Choice> choices() {
        var view = ClientMapEditorState.view();
        if (view == null) return List.of();
        var values = new ArrayList<Choice>();
        values.add(new Choice("day", "daySpawn", view.daySpawn()));
        values.add(new Choice("meeting", "meetingArea", view.meetingArea()));
        for (var slot : view.slots()) {
            values.add(new Choice("house " + slot.index(), "playerSlots[" + slot.index() + "].house", slot.house()));
            values.add(new Choice("seat " + slot.index(), "playerSlots[" + slot.index() + "].meetingSeat", slot.seat()));
        }
        for (int i = 0; i < view.executionPositions().size(); i++) values.add(new Choice("execution " + i, "executionPositions[" + i + "]", view.executionPositions().get(i)));
        return List.copyOf(values);
    }

    @Override
    protected void init() {
        var view = ClientMapEditorState.view();
        var choices = choices();
        if (view == null || choices.isEmpty()) { onClose(); return; }
        revision = view.revision();
        choice = Math.clamp(choice, 0, choices.size() - 1);
        var selected = choices.get(choice);
        int x = width / 2 - 150;
        int y = Math.max(24, height / 2 - 125);
        addRenderableWidget(Button.builder(Component.literal("Previous marker"), button -> changeChoice(-1)).bounds(x, y, 145, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Next marker"), button -> changeChoice(1)).bounds(x + 155, y, 145, 20).build());
        y += 26;
        addRenderableWidget(Button.builder(Component.literal("Select " + selected.command()), button -> send("select " + selected.command())).bounds(x, y, 145, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Teleport to marker"), button -> { send("goto " + selected.command()); onClose(); }).bounds(x + 155, y, 145, 20).build());
        y += 26;
        radius = new EditBox(font, x, y, 145, 20, Component.literal("Radius"));
        radius.setValue(Double.toString(selected.region() == null ? 1.5 : selected.region().radius()));
        addRenderableWidget(radius);
        addRenderableWidget(Button.builder(Component.literal("Apply radius"), button -> {
            try {
                double value = Double.parseDouble(radius.getValue());
                if (Double.isFinite(value) && value >= 0.1) send("resize " + selected.command() + " " + value);
            } catch (NumberFormatException ignored) { }
        }).bounds(x + 155, y, 145, 20).build());
        y += 26;
        addRenderableWidget(Button.builder(Component.literal("Place at your feet"), button -> {
            send("select " + selected.command()); send("place"); onClose();
        }).bounds(x, y, 145, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Face your direction"), button -> {
            if (minecraft.player != null) send("rotate " + selected.command() + " " + minecraft.player.getYRot() + " " + minecraft.player.getXRot());
        }).bounds(x + 155, y, 145, 20).build());
        y += 26;
        Button undo = addRenderableWidget(Button.builder(Component.literal("Undo"), button -> send("undo")).bounds(x, y, 145, 20).build());
        undo.active = view.canUndo();
        Button redo = addRenderableWidget(Button.builder(Component.literal("Redo"), button -> send("redo")).bounds(x + 155, y, 145, 20).build());
        redo.active = view.canRedo();
        y += 26;
        var overlays = List.of("houses", "seats", "execution", "meeting", "play-area", "issues", "order", "pairing", "day");
        for (int i = 0; i < overlays.size(); i++) {
            String name = overlays.get(i);
            addRenderableWidget(Button.builder(Component.literal(name + (ClientMapEditorState.overlay(name) ? " on" : " off")), button -> {
                boolean enabled = !ClientMapEditorState.overlay(name);
                ClientMapEditorState.overlay(name, enabled);
                send("overlay " + name + " " + enabled);
                button.setMessage(Component.literal(name + (enabled ? " on" : " off")));
            }).bounds(x + i % 3 * 102, y + i / 3 * 23, 96, 20).build());
        }
        addRenderableWidget(Button.builder(Component.literal("Deselect tool"), button -> { send("select none"); onClose(); })
            .bounds(x, y + 72, 300, 20).build());
    }

    private void changeChoice(int delta) {
        choice = Math.floorMod(choice + delta, choices().size());
        clearWidgets();
        init();
        send("select " + choices().get(choice).command());
    }

    private void send(String command) {
        if (minecraft.player != null) minecraft.player.connection.sendCommand("veiled map edit " + command);
    }

    @Override
    public void tick() {
        if (ClientMapEditorState.view() == null) onClose();
        else if (ClientMapEditorState.view().revision() != revision) { clearWidgets(); init(); }
    }

    @Override
    public boolean isPauseScreen() { return false; }

    @Override
    public void extractRenderState(net.minecraft.client.gui.GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        graphics.text(font, title, width / 2 - font.width(title) / 2, Math.max(10, height / 2 - 125), 0xFFFFFFFF, true);
    }
}
