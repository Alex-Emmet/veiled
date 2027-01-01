package net.methanium.veiled.client.editor.navigation;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.client.VeiledClientActions;
import net.methanium.veiled.client.editor.ClientMapEditorState;
import net.methanium.veiled.client.editor.EditorOperationTracker;
import net.methanium.veiled.client.editor.navigation.PathEditorGeometry.DestinationStatus;
import net.methanium.veiled.client.session.ClientHandState;
import net.methanium.veiled.game.mechanics.meeting.HandState;
import net.methanium.veiled.map.authoring.MapEditorAction;
import net.methanium.veiled.map.model.geometry.VerticalPlayBounds;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.methanium.veiled.map.navigation.PathPointPlacement;
import net.methanium.veiled.map.persistence.PathSourceRepository.Destination;
import net.methanium.veiled.map.validation.PathIssueSubject;
import net.methanium.veiled.network.payload.cartography.CartographyEditorAckPayload;
import net.methanium.veiled.network.payload.cartography.MapEditorActionPayload;
import net.methanium.veiled.network.payload.cartography.MapEditorPathPreviewPayload;
import net.methanium.veiled.network.payload.cartography.PathEditProtocol;
import net.methanium.veiled.network.payload.cartography.PathPreviewProtocol;
import net.methanium.veiled.network.view.cartography.MapEditorAreaView;
import net.methanium.veiled.network.view.cartography.MapEditorIssueView;
import net.methanium.veiled.network.view.cartography.MapEditorView;
import net.methanium.veiled.position.boundary.CompiledBoundaryVolume;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

public final class PathEditorTool {
    public enum Mode { LINK, MOVE, SPLIT, PREFERENCE }

    record Overlay(PathEditorGeometry geometry, ClientPathPreview compiled, Vec3 source, UUID splitLink, PathEditorHit hit, Vec3 previewEnd, Predicate<AABB> visible) {}
    private record Pending(EditorOperationTracker.Ticket ticket, MapEditorActionPayload payload, long generation, long retryAt) {}

    private static final PathEditorState state = new PathEditorState();
    private static final ClientPathEdits durableEdits = new ClientPathEdits();
    private static final EditorOperationTracker operations = new EditorOperationTracker();
    private static final long RETRY_NANOS = 4_000_000_000L;
    private static final int PICK_RADIUS_PIXELS = 7;
    private static final ClientPathPreview preview = new ClientPathPreview();
    private static PathNetworkDefinition paths = PathNetworkDefinition.EMPTY;
    private static PathEditorGeometry baseGeometry = new PathEditorGeometry(paths);
    private static PathEditorGeometry sourceGeometry = baseGeometry;
    private static List<Destination> destinations = List.of();
    private static List<MapEditorIssueView> issues = List.of();
    private static Set<UUID> brokenDestinations = Set.of();
    private static MapEditorAreaView area;
    private static VerticalPlayBounds vertical;
    private static CompiledBoundaryVolume boundary;
    private static boolean invalidBoundary;
    private static UUID session;
    private static long draftRevision = -1;
    private static long worldRevision = -1;
    private static long sourceRevision = -1;
    private static long repositoryRevision = -1;
    private static Pending pending;
    private static Consumer<UUID> pointPicker;

    private PathEditorTool() {}

    public static void stop() {
        preview.stop();
        ClientPathSource.stop();
    }

    public static boolean enabled() { return state.enabled(); }

    public static void setEnabled(boolean enabled) {
        state.setEnabled(enabled && ClientMapEditorState.view() != null);
        if (!state.enabled()) pointPicker = null;
    }

    public static void screenOpened() {
        pointPicker = null;
        state.setDirection(PathLink.Direction.BOTH);
    }

    static void focusLost() {
        if (pointPicker == null) screenOpened();
        else state.invalidateHover();
    }

    public static void pickPoint(Consumer<UUID> result) {
        startEdit(Mode.LINK);
        if (ClientMapEditorState.view() != null) pointPicker = result;
    }

    public static void startEdit(Mode mode) {
        var client = Minecraft.getInstance();
        if (!inEditor(client)) return;
        state.setMode(mode);
        if (ClientHandState.get(client.player.getUUID()) != HandState.POINTING) {
            VeiledClientActions.toggleHand(HandState.POINTING);
        }
    }

    public static void startLink(PathLink.Direction direction) {
        startEdit(Mode.LINK);
        state.setDirection(direction);
    }

    public static boolean scrollSource(Minecraft client, double scroll) {
        var view = ClientMapEditorState.view();
        if (scroll == 0 || !active(client) || !view.pathSource().windowed()) return false;
        if (pointPicker == null && !client.hasControlDown()) return false;
        ClientPathSource.changePointPage(scroll < 0);
        state.invalidateHover();
        return true;
    }

    public static boolean active(Minecraft client) {
        return enabled() && pointing(client) && client.isWindowActive()
            && client.gui.screen() == null && client.gui.overlay() == null;
    }

    private static boolean pointing(Minecraft client) {
        return inEditor(client) && ClientHandState.get(client.player.getUUID()) == HandState.POINTING;
    }

    private static boolean inEditor(Minecraft client) {
        var view = ClientMapEditorState.view();
        return view != null && client.player != null && client.level != null
            && client.level.dimension().identifier().toString().equals(view.levelId());
    }

    public static void install(MapEditorView view) {
        UUID incomingSession = view == null ? null : view.sessionId();
        if (!Objects.equals(session, incomingSession)) {
            state.setEnabled(false);
            screenOpened();
            operations.clear();
            preview.clear();
            pending = null;
            paths = PathNetworkDefinition.EMPTY;
            baseGeometry = new PathEditorGeometry(paths);
            sourceGeometry = baseGeometry;
            destinations = List.of();
            issues = List.of();
            brokenDestinations = Set.of();
            session = incomingSession;
        }

        long incomingDraftRevision = view == null ? -1 : view.draftRevision();
        long incomingWorldRevision = view == null ? -1 : view.evidence().current().worldRevision();
        long incomingSourceRevision = view == null ? -1 : view.pathSource().revision();
        long incomingRepositoryRevision = view == null ? -1 : view.pathSource().repositoryRevision();
        if (repositoryRevision != incomingRepositoryRevision && state.splitLink() != null) state.setMode(Mode.LINK);
        if (draftRevision != incomingDraftRevision || worldRevision != incomingWorldRevision
                || sourceRevision != incomingSourceRevision || repositoryRevision != incomingRepositoryRevision) {
            state.invalidateHover();
            preview.clear();
            draftRevision = incomingDraftRevision;
            worldRevision = incomingWorldRevision;
            sourceRevision = incomingSourceRevision;
            repositoryRevision = incomingRepositoryRevision;
        }

        var incomingArea = view == null ? null : view.playArea();
        if (!Objects.equals(area, incomingArea)) {
            state.invalidateHover();
            area = incomingArea;
            boundary = null;
            invalidBoundary = false;
            try {
                boundary = area == null ? null : PathPointPlacement.boundary(area.shape(), area.contract());
            } catch (IllegalArgumentException rejected) {
                invalidBoundary = true;
            }
        }
        var limits = view == null ? null : view.verticalBounds();
        var incomingVertical = limits == null ? null : new VerticalPlayBounds(limits.minY(), limits.maxY());
        if (!Objects.equals(vertical, incomingVertical)) {
            state.invalidateHover();
            vertical = incomingVertical;
        }
        var incomingDestinations = PathEditorDestinations.from(view).stream().map(PathEditorDestinations.Entry::value).toList();
        boolean changedDestinations = !destinations.equals(incomingDestinations);
        if (changedDestinations) {
            destinations = incomingDestinations;
            refreshGeometry();
        }
        var incomingIssues = view == null ? List.<MapEditorIssueView>of() : view.issues();
        if (changedDestinations || !issues.equals(incomingIssues)) {
            issues = incomingIssues;
            var broken = new HashSet<UUID>();
            for (var issue : issues) {
                if (!(issue.pathSubject() instanceof PathIssueSubject.Binding binding)) continue;
                if (binding.objectId() != null) broken.add(binding.objectId());
                else for (var destination : destinations) {
                    if (DestinationKey.of(destination.target()).equals(binding.destination()))
                        broken.add(destination.id());
                }
            }
            brokenDestinations = Set.copyOf(broken);
        }
        complete(view);
    }

    static void installSource(PathNetworkDefinition source, PathEditorGeometry preparedGeometry) {
        paths = source;
        baseGeometry = preparedGeometry;
        refreshGeometry();
        complete(ClientMapEditorState.view());
        var view = ClientMapEditorState.view();
        if (view != null && !view.pathSource().windowed()) preview.verify(Minecraft.getInstance(), source);
    }

    private static void refreshGeometry() {
        sourceGeometry = baseGeometry.withDestinations(paths, destinations, repositoryRevision >= 0);
        state.reconcile(sourceGeometry.points()::containsKey,
            link -> repositoryRevision >= 0 || sourceGeometry.links().containsKey(link), sourceGeometry.destinations()::containsKey);
    }

    public static void installPreview(MapEditorPathPreviewPayload payload) {
        var view = ClientMapEditorState.view();
        if (view == null || !payload.sessionId().equals(session) || payload.draftRevision() != draftRevision
                || payload.worldRevision() != worldRevision || payload.pathSourceRevision() != sourceRevision
                || payload.repositoryRevision() != repositoryRevision) return;
        preview.install(payload);
        if (!view.pathSource().windowed() && ClientPathSource.source(view) != null) preview.verify(Minecraft.getInstance(), paths);
        state.invalidateHover();
    }

    public static void installPreviewPage(PathPreviewProtocol.Page page) {
        if (ClientPathSource.source(ClientMapEditorState.view()) != null) {
            preview.accept(page, sourceGeometry, state::invalidateHover);
        }
    }

    public static void acknowledge(CartographyEditorAckPayload ack) {
        operations.acknowledge(ack);
        complete(ClientMapEditorState.view());
    }

    public static void acknowledge(PathEditProtocol.Ack ack) {
        durableEdits.acknowledge(Minecraft.getInstance(), ClientMapEditorState.view(), ack);
    }

    private static void complete(MapEditorView view) {
        if (pending == null) return;
        var status = operations.status(pending.ticket(), view, verified ->
            verified.sessionId().equals(session) && verified.draftRevision() == draftRevision
                && ClientPathSource.source(verified) == paths);
        if (status == EditorOperationTracker.Status.PENDING) return;
        if (status == EditorOperationTracker.Status.ACCEPTED)
            state.accepted(pending.payload().action(), pending.generation());
        pending = null;
    }

    public static void tick(Minecraft client) {
        boolean pointing = pointing(client);
        if (pointing != enabled()) setEnabled(pointing);
        PathEditorInput.reconcile(client);
        var selected = state.source();
        ClientPathSource.tick(client, selected instanceof PathEditorHit.Point point ? point.id() : null,
            selected instanceof PathEditorHit.Destination destination ? destination.id() : null, destinations);
        durableEdits.tick(client, ClientMapEditorState.view(), state);
        if (inEditor(client) && ClientPathSource.source(ClientMapEditorState.view()) != null)
            preview.tick(client.gameRenderer.mainCamera().position());
        if (pending == null || System.nanoTime() < pending.retryAt()) return;
        ClientPlayNetworking.send(pending.payload());
        pending = new Pending(pending.ticket(), pending.payload(), pending.generation(), System.nanoTime() + RETRY_NANOS);
    }

    public static Component hint(Minecraft client) {
        if (pointPicker != null) {
            if (ClientPathSource.changingPointPage() || ClientPathSource.source(ClientMapEditorState.view()) == null) {
                return Component.translatable(ClientPathSource.statusKey());
            }
            var key = state.hit() instanceof PathEditorHit.Point ? "pick_binding_point" : "aim_binding_point";
            if (ClientMapEditorState.view().pathSource().windowed()) key += "_window";
            return Component.translatable("hud.veiled.map_editor.paths." + key,
                client.options.keyAttack.getTranslatedKeyMessage(), client.options.keyUse.getTranslatedKeyMessage());
        }
        if (ClientPathSource.source(ClientMapEditorState.view()) == null)
            return Component.translatable(ClientPathSource.statusKey());
        String key = state.editHint();
        String idle = preview.waitingForMemory() ? "preview_waiting_for_memory" : preview.loading() ? "loading_preview" : "aim";
        if (key == null) key = switch (state.hit()) {
            case null -> idle;
            case PathEditorHit.Point point -> state.source() == null ? "select_point"
                : state.source().equals(point) ? "cancel_selected"
                : state.source() instanceof PathEditorHit.Destination ? state.oneWay() ? "connect_forward_departure" : "connect_departure"
                : state.oneWay() ? "connect_forward_point" : "connect_point";
            case PathEditorHit.Destination destination -> state.source() == null ? switch (destinationStatus(destination.id())) {
                case BROKEN -> "inspect_broken_destination";
                case EXPLICIT -> "inspect_explicit_destination";
                case AUTOMATIC, UNKNOWN -> "select_destination";
            }
                : state.source().equals(destination) ? "cancel_destination"
                : state.source() instanceof PathEditorHit.Destination ? "cannot_connect_destinations" : "connect_approach";
            case PathEditorHit.Approach approach -> approach.explicit() ? "edit_approach" : "inspect_approach";
            case PathEditorHit.Link link -> preview.installed() ? "delete_compiled_link" : "delete_link";
            case PathEditorHit.Terrain terrain -> terrain.supported() ? "create_point" : "invalid_placement";
            case PathEditorHit.Miss ignored -> state.source() == null ? idle : "cancel_link";
        };
        var link = state.hit() instanceof PathEditorHit.Link hovered ? sourceGeometry.links().get(hovered.id()) : null;
        var preference = link == null ? PathLink.Preference.NORMAL : link.preference();
        return Component.translatable("hud.veiled.map_editor.paths." + (editPending() ? "pending" : key),
            client.options.keyAttack.getTranslatedKeyMessage(), client.options.keyUse.getTranslatedKeyMessage(),
            preferenceName(preference), preferenceName(preference.next()));
    }

    private static Component preferenceName(PathLink.Preference preference) {
        return Component.translatable("hud.veiled.map_editor.paths.preference." + preference.name().toLowerCase(Locale.ROOT));
    }

    static void click(Minecraft client, boolean attack) {
        var view = ClientMapEditorState.view();
        if (view == null || !active(client)) return;
        if (pointPicker != null) {
            UUID selected = state.hit() instanceof PathEditorHit.Point point ? point.id() : null;
            if (!attack || selected != null && !ClientPathSource.changingPointPage() && ClientPathSource.source(view) != null) {
                var complete = pointPicker;
                pointPicker = null;
                complete.accept(attack ? selected : null);
            }
            return;
        }
        if (ClientPathSource.source(view) == null) return;
        if (!editPending() && !view.saving() && state.inspects(attack)) {
            switch (state.hit()) {
                case PathEditorHit.Destination destination -> ClientMapEditorState.panel().openPathInspector(destination.id(), null);
                case PathEditorHit.Approach approach -> ClientMapEditorState.panel().openPathInspector(approach.destinationId(), approach.pointId());
                default -> { }
            }
            return;
        }

        var action = state.click(attack, editPending() || view.saving(), sourceGeometry.links()::get);
        if (action != null) submit(action);
    }

    public static boolean editPending() {
        return pending != null || durableEdits.pending(Minecraft.getInstance(), ClientMapEditorState.view());
    }

    public static void submit(MapEditorAction action) {
        var view = ClientMapEditorState.view();
        if (view == null || view.saving() || editPending() || ClientPathSource.source(view) == null) return;
        if (view.pathSource().windowed()) {
            if (action instanceof MapEditorAction.PathEdit edit) {
                durableEdits.submit(Minecraft.getInstance(), view, edit, state.generation());
            }
            return;
        }

        var operation = UUID.randomUUID();
        var payload = new MapEditorActionPayload(view.sessionId(), view.draftRevision(), operation, action);
        var ticket = operations.track(view.sessionId(), operation, view.draftRevision());
        pending = new Pending(ticket, payload, state.generation(), System.nanoTime() + RETRY_NANOS);
        ClientPlayNetworking.send(payload);
    }

    static Overlay overlay(Minecraft client, CameraRenderState camera) {
        if (!inEditor(client) || ClientPathSource.source(ClientMapEditorState.view()) == null) return null;
        var compiled = preview.installed() ? preview : null;
        var range = new AABB(camera.pos, camera.pos).inflate(2 * PathPointPlacement.RANGE);
        Predicate<AABB> visible = bounds -> range.intersects(bounds)
            && (camera.cullFrustum == null || camera.cullFrustum.isVisible(bounds));
        if (!active(client) || pointPicker != null && ClientPathSource.changingPointPage()) {
            state.invalidateHover();
            return new Overlay(sourceGeometry, compiled, null, null, null, null, visible);
        }

        var direction = new Vector3f(0, 0, -1).rotate(camera.orientation).normalize();
        double tolerance = 2.0 * PICK_RADIUS_PIXELS / (Math.max(1, client.getWindow().getHeight()) * camera.projectionMatrix.m11());
        var ray = new PathEditorPicker.Ray(camera.pos, new Vec3(direction.x, direction.y, direction.z), Math.clamp(tolerance, 0.001, 0.05));
        Predicate<Vec3> supported = feet -> !invalidBoundary && PathPointPlacement.supported(client.level, boundary, vertical, feet);
        var hit = state.placing() ? PathEditorPicker.pickTerrain(client.level, ray, supported)
            : pointPicker != null ? PathEditorPicker.pickPoint(client.level, sourceGeometry, ray, visible)
                : PathEditorPicker.pick(client.level, sourceGeometry, compiled == null ? null : compiled::query, ray, supported, visible);
        if (hit instanceof PathEditorHit.Approach approach && !approach.explicit()
                && (sourceGeometry.approved(approach)
                    || repositoryRevision >= 0 && destinationStatus(approach.destinationId()) == DestinationStatus.EXPLICIT)) {
            hit = new PathEditorHit.Approach(approach.destinationId(), approach.pointId());
        }
        state.renderHit(hit);
        var end = switch (hit) {
            case PathEditorHit.Endpoint endpoint -> position(endpoint);
            case PathEditorHit.Terrain terrain when state.placing() -> PathEditorGeometry.onSurface(terrain.feet());
            default -> ray.at(3);
        };
        return new Overlay(sourceGeometry, compiled, position(state.source()), state.splitLink(), hit, end, visible);
    }

    static DestinationStatus destinationStatus(UUID id) {
        var fallback = brokenDestinations.contains(id) ? DestinationStatus.BROKEN : ClientPathSource.destinationStatus(id);
        return sourceGeometry.destinationStatus(id, fallback);
    }

    public static boolean destinationNeedsRepair(UUID id) {
        return id != null && destinationStatus(id) == DestinationStatus.BROKEN;
    }

    private static Vec3 position(PathEditorHit.Endpoint endpoint) {
        return switch (endpoint) {
            case null -> null;
            case PathEditorHit.Point point -> sourceGeometry.points().get(point.id());
            case PathEditorHit.Destination destination -> sourceGeometry.destinations().get(destination.id());
        };
    }
}
