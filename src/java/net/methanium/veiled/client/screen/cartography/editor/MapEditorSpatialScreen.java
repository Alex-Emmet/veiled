package net.methanium.veiled.client.screen.cartography.editor;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.client.editor.*;

import net.methanium.veiled.map.authoring.MapEditorAction;
import net.methanium.veiled.map.model.position.PositionAnchor;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.model.position.PositionTarget;

import net.methanium.veiled.client.screen.widgets.VerticalScrollState;

import java.util.*;
import net.methanium.veiled.client.*;
import net.methanium.veiled.map.spatial.*;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

final class MapEditorSpatialScreen extends Screen {
    private final Screen parent;
    private SpatialEditorTarget.Kind kind;
    private String selected;
    private final MapEditorFields fields = new MapEditorFields();
    private EditBox id, label, coordinates, radius, tolerance;
    private long revision;
    private final List<Component> labels = new ArrayList<>();
    private final VerticalScrollState scroll = new VerticalScrollState();
    private int contentHeight;
    MapEditorSpatialScreen(Screen parent, SpatialEditorTarget target) {
        super(Component.translatable("screen.veiled.spatial.editor"));
        this.parent = parent; kind = target == null ? SpatialEditorTarget.Kind.LOCATION : target.kind(); selected = target == null ? "" : target.id();
    }
    private List<String> ids() {
        var view = ClientMapEditorState.view();
        return kind == SpatialEditorTarget.Kind.LOCATION ? view.spatial().locations().stream().map(NamedLocation::id).toList()
            : view.spatial().triggerVolumes().stream().map(TriggerVolume::id).toList();
    }
    @Override protected void init() {
        var view = ClientMapEditorState.view();
        if (view == null) { onClose(); return; }
        revision = view.viewRevision(); fields.begin(); labels.clear();
        int x = width / 2 - 150;
        addRenderableWidget(Button.builder(Component.translatable(kind == SpatialEditorTarget.Kind.LOCATION
            ? "screen.veiled.spatial.locations" : "screen.veiled.spatial.volumes"), ignored -> {
                kind = kind == SpatialEditorTarget.Kind.LOCATION ? SpatialEditorTarget.Kind.TRIGGER_VOLUME : SpatialEditorTarget.Kind.LOCATION;
                selected = ""; rebuildWidgets();
            }).bounds(x, 30, 300, 20).build());
        addRenderableWidget(Button.builder(Component.literal("<"), ignored -> select(-1)).bounds(x, 56, 40, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.spatial.new"), ignored -> { selected = ""; rebuildWidgets(); })
            .bounds(x + 45, 56, 210, 20).build());
        addRenderableWidget(Button.builder(Component.literal(">"), ignored -> select(1)).bounds(x + 260, 56, 40, 20).build());
        int firstContent = children().size();
        String key = kind + ":" + selected + ":";
        var location = view.spatial().locations().stream().filter(value -> value.id().equals(selected)).findFirst().orElse(null);
        var volume = view.spatial().triggerVolumes().stream().filter(value -> value.id().equals(selected)).findFirst().orElse(null);
        id = field(x, 96, "screen.veiled.spatial.id", key + "id", selected);
        boolean target = kind == SpatialEditorTarget.Kind.LOCATION;
        String position = target && location != null ? anchor(location.target()) : !target && volume != null
            ? String.join(",", Arrays.stream(new double[]{volume.minX(), volume.minY(), volume.minZ(), volume.maxX(), volume.maxY(), volume.maxZ()})
                .mapToObj(Double::toString).toList()) : target ? here() : "0,0,0,1,1,1";
        coordinates = field(x, 134, target ? "screen.veiled.spatial.anchor" : "screen.veiled.spatial.extent", key + "coordinates", position);
        if (target) {
            label = field(x, 172, "screen.veiled.spatial.label", key + "label", location == null ? "" : location.labelKey());
            radius = field(x, 210, "screen.veiled.map_editor.radius", key + "radius", location == null ? "1.5" : Double.toString(location.target().radius()));
            tolerance = field(x, 248, "screen.veiled.map_editor.vertical_tolerance", key + "tolerance", location == null ? "1.5" : Double.toString(location.target().target().verticalTolerance()));
        }
        int y = target ? 280 : 172;
        if (target) addRenderableWidget(Button.builder(Component.translatable("screen.veiled.spatial.move_here"), ignored -> coordinates.setValue(here()))
            .bounds(x, y, 300, 20).build());
        y += target ? 26 : 0;
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.spatial.apply"), ignored -> apply()).bounds(x, y, 195, 20).build()).active = !view.saving() && fields.conflicts().isEmpty();
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.spatial.remove"), ignored -> {
            MapEditorTools.send(target ? new MapEditorAction.RemoveLocation(selected) : new MapEditorAction.RemoveTriggerVolume(selected));
        }).bounds(x + 200, y, 100, 20).build()).active = !selected.isBlank() && !view.saving();
        if (target && location != null) {
            y += 26;
            var destination = net.methanium.veiled.client.editor.navigation.PathEditorDestinations.from(view).stream()
                .filter(entry -> entry.value().presentation().map(value -> value.id().equals(location.id())).orElse(false))
                .findFirst().orElseThrow();
            addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.path_binding.title"),
                ignored -> minecraft.gui.setScreen(new MapEditorPathBindingScreen(this, destination.value().id(), null, null)))
                .bounds(x, y, 300, 20).build());
        }
        if (!fields.conflicts().isEmpty()) {
            y += 26;
            addRenderableWidget(Button.builder(Component.translatable("screen.veiled.spatial.reload_conflicts"), ignored -> {
                for (var conflict : fields.conflicts().keySet()) fields.acceptServer(conflict);
                rebuildWidgets();
            }).bounds(x, y, 300, 20).build());
        }
        contentHeight = y + 24 - 80;
        scroll.clamp(contentHeight, height - 116);
        for (int i = firstContent; i < children().size(); i++) if (children().get(i) instanceof AbstractWidget widget) {
            widget.setY(widget.getY() - scroll.offset());
            widget.visible = widget.getY() >= 80 && widget.getY() + widget.getHeight() <= height - 36;
        }
        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back"), ignored -> onClose()).bounds(x, height - 28, 300, 20).build());
        var focused = fields.focusedBox();
        if (focused != null && focused.visible) setInitialFocus(focused);
    }
    private EditBox field(int x, int y, String labelKey, String key, String saved) {
        labels.add(Component.translatable(labelKey));
        var box = new EditBox(font, x, y, 300, 20, Component.translatable(labelKey));
        box.setMaxLength(256); fields.bind(key, box, saved); return addRenderableWidget(box);
    }
    private String here() {
        var player = minecraft.player;
        return player == null ? "0,64,0,0,0" : player.getX() + "," + player.getY() + "," + player.getZ() + "," + player.getYRot() + "," + player.getXRot();
    }
    private static String anchor(PositionRegion region) { return region.x() + "," + region.y() + "," + region.z() + "," + region.yaw() + "," + region.pitch(); }
    private void select(int direction) {
        var ids = ids();
        if (!ids.isEmpty()) selected = ids.get(Math.floorMod(ids.indexOf(selected) + direction, ids.size()));
        rebuildWidgets();
    }
    private void apply() {
        try {
            var values = Arrays.stream(coordinates.getValue().split(",")).map(String::trim).mapToDouble(Double::parseDouble).toArray();
            if (kind == SpatialEditorTarget.Kind.LOCATION) {
                if (values.length != 5) throw new IllegalArgumentException("Expected x,y,z,yaw,pitch");
                var target = new PositionTarget(new PositionAnchor(values[0], values[1], values[2], (float) values[3], (float) values[4]),
                    Double.parseDouble(radius.getValue()), Double.parseDouble(tolerance.getValue()));
                MapEditorTools.send(new MapEditorAction.PutLocation(new NamedLocation(id.getValue(), label.getValue(), new PositionRegion(target))));
            } else {
                if (values.length != 6) throw new IllegalArgumentException("Expected minX,minY,minZ,maxX,maxY,maxZ");
                MapEditorTools.send(new MapEditorAction.PutTriggerVolume(new TriggerVolume(id.getValue(), values[0], values[1], values[2], values[3], values[4], values[5])));
            }
        } catch (IllegalArgumentException failure) {
            net.methanium.veiled.client.hud.ClientUiState.showError("spatial_editor", title,
                Component.translatable("screen.veiled.spatial.invalid"), List.of(Component.literal(failure.getMessage())));
        }
    }
    @Override public void tick() {
        var view = ClientMapEditorState.view();
        if (view == null) onClose(); else if (view.viewRevision() != revision) { fields.rememberFocus(getFocused()); rebuildWidgets(); }
    }
    @Override public void extractRenderState(net.minecraft.client.gui.GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        graphics.centeredText(font, title, width / 2, 12, 0xFFFFFFFF);
        for (int i = 0; i < labels.size(); i++) {
            int y = 84 + i * 38 - scroll.offset();
            if (y >= 80 && y + font.lineHeight <= height - 36) graphics.text(font, labels.get(i), width / 2 - 150, y, 0xFFFFFFFF, true);
        }
    }
    @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        if (scroll.scroll(vertical, contentHeight, height - 116)) { fields.rememberFocus(getFocused()); rebuildWidgets(); return true; }
        return super.mouseScrolled(x, y, horizontal, vertical);
    }
    @Override public boolean isPauseScreen() { return false; }
    @Override public void onClose() { minecraft.gui.setScreen(ClientMapEditorState.view() == null ? null : parent); }
}
