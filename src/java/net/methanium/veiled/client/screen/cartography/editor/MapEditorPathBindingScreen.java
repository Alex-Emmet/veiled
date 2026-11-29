package net.methanium.veiled.client.screen.cartography.editor;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import net.methanium.veiled.client.editor.ClientMapEditorState;
import net.methanium.veiled.client.editor.navigation.ClientPathSource;
import net.methanium.veiled.client.editor.navigation.PathEditorDestinations;
import net.methanium.veiled.client.editor.navigation.PathEditorTool;
import net.methanium.veiled.map.authoring.MapEditorAction.EditPathBinding;
import net.methanium.veiled.map.authoring.MapEditorAction.EditPathBinding.Mode;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.map.navigation.PathDestinationBinding;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.methanium.veiled.map.navigation.PathPoint;
import net.methanium.veiled.map.spatial.SpatialDestinations;
import net.methanium.veiled.map.validation.PathIssueSubject;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.MultiLineTextWidget;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

final class MapEditorPathBindingScreen extends Screen {
    private static final String TEXT = "screen.veiled.map_editor.path_binding.";

    private record Destination(UUID object, DestinationKey key, Component label, boolean present, PathDestinationBinding binding) {}
    private record Marker(UUID id, Component label, boolean present) {}

    private final Screen parent;
    private final UUID session;
    private String selectedDestination;
    private DestinationKey issueDestination;
    private UUID selectedMarker;
    private long revision;
    private PathNetworkDefinition displayedSource;
    private String sourceStatus;
    private boolean editPending;
    private UUID awaitingApproaches;
    private UUID displayedDestination;
    private boolean needsRepair;

    MapEditorPathBindingScreen(Screen parent, UUID focus, UUID point, DestinationKey issue) {
        super(Component.translatable(TEXT + "title"));
        this.parent = parent;
        session = ClientMapEditorState.view().sessionId();
        selectedDestination = focus == null ? null : focus.toString();
        selectedMarker = point;
        ClientPathSource.inspectPoint(point);
        issueDestination = issue;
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
        int y = Math.max(30, (height - 192) / 2);
        addRenderableOnly(new StringWidget(x, 12, panel, 12, title, font));
        var back = button(Component.translatable("gui.veiled.back"), x, y + 128, panel, true, this::onClose);

        displayedSource = ClientPathSource.source(view);
        sourceStatus = ClientPathSource.statusKey();
        editPending = PathEditorTool.editPending();
        awaitingApproaches = null;
        displayedDestination = null;
        needsRepair = false;
        if (displayedSource == null) {
            button(Component.translatable(sourceStatus), x, y, panel, false, () -> {});
            return;
        }

        var options = new LinkedHashMap<String, Destination>();
        var entries = PathEditorDestinations.from(view);
        var objects = entries.stream().map(PathEditorDestinations.Entry::value).toList();
        var bindingsByObject = new LinkedHashMap<UUID, PathDestinationBinding>();
        var unresolved = new ArrayList<PathDestinationBinding>();
        for (var binding : displayedSource.destinationBindings().stream()
                .sorted(java.util.Comparator.comparing(value -> value.objectId() == null)).toList()) {
            var object = binding.objectId() == null ? null : SpatialDestinations.resolve(binding, objects);
            if (object == null || bindingsByObject.putIfAbsent(object.id(), binding) != null) unresolved.add(binding);
        }
        for (var entry : entries) {
            var object = entry.value();
            var key = DestinationKey.of(object.target());
            options.put(object.id().toString(), new Destination(object.id(), key, entry.label(), true, bindingsByObject.get(object.id())));
        }
        int missing = 0;
        for (var binding : unresolved) {
            options.put(binding.identity(), new Destination(binding.objectId(), binding.destination(),
                Component.translatable(TEXT + "missing_destination", ++missing), false, binding));
        }

        if (issueDestination != null) {
            for (var option : options.entrySet()) {
                var value = option.getValue();
                if (issueDestination.equals(value.key())
                        || value.binding() != null && issueDestination.equals(value.binding().destination())) {
                    selectedDestination = option.getKey();
                    break;
                }
            }
            issueDestination = null;
        }

        var identities = List.copyOf(options.keySet());
        var destination = options.getOrDefault(selectedDestination, identities.isEmpty() ? null : options.get(identities.getFirst()));
        if (destination == null) {
            button(Component.translatable(TEXT + "no_destinations"), x, y, panel, false, () -> {});
        } else {
            if (!options.containsKey(selectedDestination)) selectedDestination = identities.getFirst();
            button(Component.translatable(TEXT + "destination", destination.label()), x, y, panel, identities.size() > 1, () -> {
                selectedDestination = identities.get((identities.indexOf(selectedDestination) + 1) % identities.size());
                selectPoint(null);
                refresh();
            });
            if (view.pathSource().windowed()) {
                ClientPathSource.inspectDestination(destination.object());
                if (!ClientPathSource.hasDestination(destination.object())) {
                    awaitingApproaches = destination.object();
                    button(Component.translatable(sourceStatus), x, y + 24, panel, false, () -> {});
                    return;
                }
            }
            displayedDestination = destination.object();
            needsRepair = PathEditorTool.destinationNeedsRepair(displayedDestination);
            var binding = destination.binding();
            var approved = binding == null ? List.<UUID>of() : binding.pointIds();
            var points = new HashMap<UUID, PathPoint>();
            for (var point : displayedSource.points()) points.put(point.id(), point);
            var approvedMarkers = approved.stream().map(id -> marker(id, points.get(id))).toList();
            var marker = selectedMarker == null ? approvedMarkers.stream().findFirst().orElse(null) : marker(selectedMarker, points.get(selectedMarker));
            boolean writable = !view.saving() && !editPending;
            boolean editable = destination.present() && writable;
            int nextApproved = approvedMarkers.indexOf(marker) + 1;
            boolean hasAnotherPage = ClientPathSource.hasAnotherApproachPage(destination.object());
            boolean pageApproaches = nextApproved >= approvedMarkers.size() && hasAnotherPage;
            var issue = view.issues().stream().filter(value -> value.pathSubject() instanceof PathIssueSubject.Binding subject
                && (subject.objectId() != null ? subject.objectId().equals(destination.object())
                    : binding != null && subject.destination().equals(binding.destination())))
                .findFirst().orElse(null);
            boolean broken = binding != null && (!destination.present() || approved.isEmpty() && !hasAnotherPage
                || approvedMarkers.stream().anyMatch(value -> !value.present()) || issue != null
                || needsRepair);
            String policy = binding == null ? "automatic" : broken ? "broken" : "explicit";
            button(Component.translatable(TEXT + policy), x, y + 24, panel, false, () -> {});
            int controlsY = y + 48;
            if (issue != null) {
                var diagnostic = new MultiLineTextWidget(x, controlsY, Component.translatable("validation.veiled." + issue.code(),
                    issue.arguments().toArray()), font).setMaxWidth(panel);
                addRenderableOnly(diagnostic);
                controlsY += diagnostic.getHeight() + 4;
            }
            back.setY(controlsY + 104);
            if (marker != null && selectedMarker == null) selectPoint(marker.id());
            boolean approvedMarker = marker != null && approved.contains(marker.id());
            Component status = marker == null ? Component.translatable(TEXT + "select_point")
                : Component.translatable(TEXT + (approvedMarker ? "approved_marker" : "marker"), marker.label());
            addRenderableOnly(new StringWidget(x, controlsY, panel, 20, status, font));
            controlsY += 24;
            button(Component.translatable(TEXT + "pick_point"), x, controlsY, half, editable, () -> {
                boolean pathToolWasEnabled = PathEditorTool.enabled();
                minecraft.gui.setScreen(null);
                PathEditorTool.pickPoint(point -> {
                    var current = ClientMapEditorState.view();
                    if (current == null || !session.equals(current.sessionId())) return;
                    if (point != null) selectPoint(point);
                    if (!pathToolWasEnabled) {
                        net.methanium.veiled.client.VeiledClientActions.toggleHand(
                            net.methanium.veiled.game.mechanics.meeting.HandState.POINTING);
                    }
                    minecraft.gui.setScreen(this);
                });
            });
            button(Component.translatable(TEXT + (pageApproaches ? "more_approaches" : "next_approved")), x + half + gap, controlsY, half,
                pageApproaches || approvedMarkers.size() > (approvedMarker ? 1 : 0), () -> {
                    if (pageApproaches) {
                        selectPoint(null);
                        ClientPathSource.advanceApproachPage(destination.object());
                    } else {
                        selectPoint(approvedMarkers.get(nextApproved % approvedMarkers.size()).id());
                    }
                    refresh();
                });
            boolean available = editable && marker != null && marker.present();
            button(Component.translatable(TEXT + "replace"), x, controlsY + 24, half, available,
                () -> send(destination, Mode.REPLACE, selectedMarker));
            button(Component.translatable(TEXT + "add"), x + half + gap, controlsY + 24, half, available && !approvedMarker,
                () -> send(destination, Mode.ADD, selectedMarker));
            button(Component.translatable(TEXT + "remove"), x, controlsY + 48, half,
                editable && approvedMarker, () -> send(destination, Mode.REMOVE, selectedMarker));
            button(Component.translatable(TEXT + "use_automatic"), x + half + gap, controlsY + 48, half, writable && binding != null,
                () -> send(destination, Mode.AUTOMATIC, null));
        }
    }

    private Marker marker(UUID id, PathPoint point) {
        return point == null ? new Marker(id, Component.translatable(TEXT + "missing_marker"), false)
            : new Marker(id, Component.literal(String.format(Locale.ROOT, "%.2f, %.2f, %.2f", point.x(), point.y(), point.z())), true);
    }

    private void selectPoint(UUID point) {
        selectedMarker = point;
        ClientPathSource.inspectPoint(point);
    }

    private void send(Destination destination, Mode mode, UUID point) {
        var object = destination.object();
        PathEditorTool.submit(new EditPathBinding(object, object == null ? destination.key() : null, mode, point));
    }

    private Button button(Component label, int x, int y, int width, boolean active, Runnable action) {
        var widget = addRenderableWidget(Button.builder(label, button -> action.run()).bounds(x, y, width, 20).build());
        widget.active = active;
        return widget;
    }

    private void refresh() {
        clearWidgets();
        init();
    }

    @Override
    public void tick() {
        var view = ClientMapEditorState.view();
        if (view == null || !view.sessionId().equals(session)) onClose();
        else if (view.viewRevision() != revision || displayedSource != ClientPathSource.source(view)
                || awaitingApproaches != null && ClientPathSource.hasDestination(awaitingApproaches)
                || needsRepair != PathEditorTool.destinationNeedsRepair(displayedDestination)
                || !sourceStatus.equals(ClientPathSource.statusKey()) || editPending != PathEditorTool.editPending()) refresh();
    }

    @Override
    public void onClose() {
        ClientPathSource.inspectDestination(null);
        ClientPathSource.inspectPoint(null);
        var view = ClientMapEditorState.view();
        minecraft.gui.setScreen(view != null && view.sessionId().equals(session) ? parent : null);
    }

    @Override
    public boolean isPauseScreen() { return false; }
}
