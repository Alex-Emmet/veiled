package net.methanium.veiled.client.screen.cartography.editor;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import net.methanium.veiled.client.editor.ClientMapEditorState;
import net.methanium.veiled.client.editor.MapEditorTools;
import net.methanium.veiled.client.editor.navigation.ClientPathSource;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.methanium.veiled.map.authoring.MapEditorAction.EditPathBinding;
import net.methanium.veiled.map.authoring.MapEditorAction.EditPathBinding.Mode;
import net.methanium.veiled.map.authoring.target.EditorTargetKind;
import net.methanium.veiled.map.model.position.PositionAnchor;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.model.position.PositionTarget;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

final class MapEditorPathBindingScreen extends Screen {
    private static final String TEXT = "screen.veiled.map_editor.path_binding.";

    private record Destination(DestinationKey key, Component label, boolean present) {}
    private record Marker(UUID id, Component label, boolean present) {}

    private final MapEditorScreen editor;
    private final UUID session;
    private DestinationKey selectedDestination;
    private UUID selectedMarker;
    private long revision;
    private PathNetworkDefinition displayedSource;
    private String sourceStatus;

    MapEditorPathBindingScreen(MapEditorScreen editor, DestinationKey focus) {
        super(Component.translatable(TEXT + "title"));
        this.editor = editor;
        session = ClientMapEditorState.view().sessionId();
        selectedDestination = focus;
    }

    static DestinationKey key(MapEditorScreen.Choice choice) {
        var region = choice.region();
        if (region == null || choice.target().kind() == EditorTargetKind.MEETING_AREA) return null;
        return DestinationKey.of(new PositionRegion(new PositionTarget(
            new PositionAnchor(region.x(), region.y(), region.z(), region.yaw(), region.pitch()),
            region.radius(), region.verticalTolerance())));
    }

    @Override
    protected void init() {
        var view = ClientMapEditorState.view();
        if (view == null || !view.sessionId().equals(session)) return;
        revision = view.viewRevision();
        int panel = Math.min(300, width - 24);
        int x = (width - panel) / 2;
        int gap = 4;
        int half = (panel - gap) / 2;
        int y = Math.max(30, (height - 144) / 2);
        addRenderableOnly(new StringWidget((width - font.width(title)) / 2, 12, title, font));
        button(Component.translatable("gui.veiled.back"), x, y + 104, panel, true, this::onClose);

        displayedSource = ClientPathSource.source(view);
        sourceStatus = ClientPathSource.statusKey();
        if (displayedSource == null) {
            button(Component.translatable(sourceStatus), x, y, panel, false, () -> {});
            return;
        }

        var options = new LinkedHashMap<DestinationKey, Destination>();
        for (var choice : editor.choices()) {
            var key = key(choice);
            if (key != null) options.putIfAbsent(key, new Destination(key, choice.label(), true));
        }
        for (var location : view.spatial().locations()) {
            var key = DestinationKey.of(location.target());
            options.putIfAbsent(key, new Destination(key, Component.translatable(location.labelKey()), true));
        }
        int missing = 0;
        for (var binding : displayedSource.destinationBindings()) {
            var key = binding.destination();
            if (!options.containsKey(key)) {
                options.put(key, new Destination(key, Component.translatable(TEXT + "missing_destination", ++missing), false));
            }
        }

        var destinations = List.copyOf(options.values());
        var destination = options.getOrDefault(selectedDestination, destinations.isEmpty() ? null : destinations.getFirst());
        if (destination == null) {
            button(Component.translatable(TEXT + "no_destinations"), x, y, panel, false, () -> {});
        } else {
            selectedDestination = destination.key();
            button(Component.translatable(TEXT + "destination", destination.label()), x, y, panel, destinations.size() > 1, () -> {
                selectedDestination = destinations.get((destinations.indexOf(destination) + 1) % destinations.size()).key();
                selectedMarker = null;
                refresh();
            });
            var approved = displayedSource.destinationBindings().stream()
                .filter(binding -> binding.destination().equals(selectedDestination))
                .findFirst().map(binding -> binding.pointIds()).orElseGet(List::of);
            var markers = new ArrayList<Marker>();
            var presentMarkers = new HashSet<UUID>();
            for (var point : displayedSource.points()) {
                var label = Component.literal(String.format(Locale.ROOT, "%.2f, %.2f, %.2f", point.x(), point.y(), point.z()));
                markers.add(new Marker(point.id(), label, true));
                presentMarkers.add(point.id());
            }
            for (var id : approved) {
                if (!presentMarkers.contains(id)) {
                    markers.add(new Marker(id, Component.translatable(TEXT + "missing_marker"), false));
                }
            }
            var marker = markers.stream().filter(value -> value.id().equals(selectedMarker)).findFirst()
                .orElseGet(() -> markers.stream().filter(value -> approved.contains(value.id())).findFirst()
                    .orElse(markers.isEmpty() ? null : markers.getFirst()));
            boolean editable = destination.present() && !view.saving();
            if (marker != null) selectedMarker = marker.id();
            boolean approvedMarker = marker != null && approved.contains(marker.id());
            Component status = marker == null ? Component.translatable(TEXT + "no_markers")
                : Component.translatable(TEXT + (approvedMarker ? "approved_marker" : "marker"), marker.label());
            button(status, x, y + 24, panel, markers.size() > 1, () -> {
                selectedMarker = markers.get((markers.indexOf(marker) + 1) % markers.size()).id();
                refresh();
            });
            boolean available = editable && marker != null && marker.present();
            button(Component.translatable(TEXT + "replace"), x, y + 48, half, available,
                () -> send(Mode.REPLACE, selectedMarker));
            button(Component.translatable(TEXT + "add"), x + half + gap, y + 48, half, available && !approvedMarker,
                () -> send(Mode.ADD, selectedMarker));
            button(Component.translatable(TEXT + "remove"), x, y + 72, half,
                editable && approvedMarker && approved.size() > 1, () -> send(Mode.REMOVE, selectedMarker));
            var automatic = Component.translatable(TEXT + (approved.isEmpty() ? "automatic" : "use_automatic"));
            button(automatic, x + half + gap, y + 72, half, !view.saving() && !approved.isEmpty(),
                () -> send(Mode.AUTOMATIC, null));
        }
    }

    private void send(Mode mode, UUID point) {
        MapEditorTools.send(new EditPathBinding(selectedDestination, mode, point));
    }

    private void button(Component label, int x, int y, int width, boolean active, Runnable action) {
        addRenderableWidget(Button.builder(label, button -> action.run()).bounds(x, y, width, 20).build()).active = active;
    }

    private void refresh() {
        clearWidgets();
        init();
    }

    @Override
    public void tick() {
        var view = ClientMapEditorState.view();
        if (view == null || !view.sessionId().equals(session)) onClose();
        else if (view.viewRevision() != revision || displayedSource != ClientPathSource.source(view) || !sourceStatus.equals(ClientPathSource.statusKey())) refresh();
    }

    @Override
    public void onClose() {
        var view = ClientMapEditorState.view();
        minecraft.gui.setScreen(view != null && view.sessionId().equals(session) ? editor : null);
    }

    @Override
    public boolean isPauseScreen() { return false; }
}
