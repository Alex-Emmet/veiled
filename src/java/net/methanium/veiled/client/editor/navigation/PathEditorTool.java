package net.methanium.veiled.client.editor.navigation;

import java.util.Objects;
import java.util.UUID;
import java.util.function.Predicate;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.client.editor.ClientMapEditorState;
import net.methanium.veiled.client.editor.EditorOperationTracker;
import net.methanium.veiled.map.model.geometry.VerticalPlayBounds;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.methanium.veiled.map.navigation.PathPointPlacement;
import net.methanium.veiled.network.payload.cartography.CartographyEditorAckPayload;
import net.methanium.veiled.network.payload.cartography.MapEditorActionPayload;
import net.methanium.veiled.network.payload.cartography.MapEditorPathPreviewPayload;
import net.methanium.veiled.network.payload.cartography.PathPreviewProtocol;
import net.methanium.veiled.network.view.cartography.MapEditorAreaView;
import net.methanium.veiled.network.view.cartography.MapEditorView;
import net.methanium.veiled.position.boundary.CompiledBoundaryVolume;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

public final class PathEditorTool {
    public enum Mode { LINK, MOVE, SPLIT }

    record Overlay(PathEditorGeometry geometry, ClientPathPreview compiled, UUID source, UUID splitLink, PathEditorHit hit, Vec3 previewEnd) {}
    private record Pending(EditorOperationTracker.Ticket ticket, MapEditorActionPayload payload, long generation, long retryAt) {}

    private static final PathEditorState state = new PathEditorState();
    private static final EditorOperationTracker operations = new EditorOperationTracker();
    private static final long RETRY_NANOS = 4_000_000_000L;
    private static final int PICK_RADIUS_PIXELS = 7;
    private static final ClientPathPreview preview = new ClientPathPreview();
    private static PathNetworkDefinition paths = PathNetworkDefinition.EMPTY;
    private static PathEditorGeometry sourceGeometry = new PathEditorGeometry(paths);
    private static MapEditorAreaView area;
    private static VerticalPlayBounds vertical;
    private static CompiledBoundaryVolume boundary;
    private static boolean invalidBoundary;
    private static UUID session;
    private static long draftRevision = -1;
    private static long worldRevision = -1;
    private static long sourceRevision = -1;
    private static Pending pending;

    private PathEditorTool() {}

    public static void stop() {
        preview.stop();
        ClientPathSource.stop();
    }

    public static boolean enabled() { return state.enabled(); }

    public static void setEnabled(boolean enabled) {
        state.setEnabled(enabled && ClientMapEditorState.view() != null);
        var client = Minecraft.getInstance();
        if (client != null) PathEditorInput.reconcile(client);
    }

    public static void screenOpened() {
        state.setMode(Mode.LINK);
    }

    public static void startEdit(Mode mode) {
        setEnabled(true);
        if (enabled()) state.setMode(mode);
    }

    public static boolean active(Minecraft client) {
        var view = ClientMapEditorState.view();
        return enabled() && view != null && client.player != null && client.isWindowActive()
            && client.gui.screen() == null && client.gui.overlay() == null && client.level != null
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
            sourceGeometry = new PathEditorGeometry(paths);
            session = incomingSession;
        }

        long incomingDraftRevision = view == null ? -1 : view.draftRevision();
        long incomingWorldRevision = view == null ? -1 : view.evidence().current().worldRevision();
        long incomingSourceRevision = view == null ? -1 : view.pathSource().revision();
        if (draftRevision != incomingDraftRevision || worldRevision != incomingWorldRevision || sourceRevision != incomingSourceRevision) {
            state.invalidateHover();
            preview.clear();
            draftRevision = incomingDraftRevision;
            worldRevision = incomingWorldRevision;
            sourceRevision = incomingSourceRevision;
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
        complete(view);
    }

    static void installSource(PathNetworkDefinition source, PathEditorGeometry preparedGeometry) {
        paths = source;
        sourceGeometry = preparedGeometry;
        state.reconcile(sourceGeometry.points()::containsKey, sourceGeometry.links()::containsKey);
        complete(ClientMapEditorState.view());
        preview.verify(Minecraft.getInstance(), source);
    }

    public static void installPreview(MapEditorPathPreviewPayload payload) {
        var view = ClientMapEditorState.view();
        if (view == null || !payload.sessionId().equals(session) || payload.draftRevision() != draftRevision
                || payload.worldRevision() != worldRevision || payload.pathSourceRevision() != view.pathSource().revision()) return;
        preview.install(payload);
        if (ClientPathSource.source(view) != null) preview.verify(Minecraft.getInstance(), paths);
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
        PathEditorInput.reconcile(client);
        ClientPathSource.tick();
        if (active(client) && ClientPathSource.source(ClientMapEditorState.view()) != null)
            preview.tick(client.gameRenderer.mainCamera().position());
        if (pending == null || System.nanoTime() < pending.retryAt()) return;
        ClientPlayNetworking.send(pending.payload());
        pending = new Pending(pending.ticket(), pending.payload(), pending.generation(), System.nanoTime() + RETRY_NANOS);
    }

    public static Component hint(Minecraft client) {
        if (ClientPathSource.source(ClientMapEditorState.view()) == null)
            return Component.translatable(ClientPathSource.statusKey());
        String key = state.editHint();
        String idle = preview.waitingForMemory() ? "preview_waiting_for_memory" : preview.loading() ? "loading_preview" : "aim";
        if (key == null) key = switch (state.hit()) {
            case null -> idle;
            case PathEditorHit.Point point -> state.source() == null ? "select_point"
                : state.source().equals(point.id()) ? "cancel_selected" : "connect_point";
            case PathEditorHit.Link link -> preview.installed() ? "delete_compiled_link" : "delete_link";
            case PathEditorHit.Terrain terrain -> terrain.supported() ? "create_point" : "invalid_placement";
            case PathEditorHit.Miss ignored -> state.source() == null ? idle : "cancel_link";
        };
        return Component.translatable("hud.veiled.map_editor.paths." + (pending == null ? key : "pending"),
            client.options.keyAttack.getTranslatedKeyMessage(), client.options.keyUse.getTranslatedKeyMessage());
    }

    static void click(Minecraft client, boolean attack) {
        var view = ClientMapEditorState.view();
        if (view == null || !active(client) || ClientPathSource.source(view) == null) return;
        var action = state.click(attack, pending != null || view.saving());
        if (action == null) return;
        var operation = UUID.randomUUID();
        var payload = new MapEditorActionPayload(view.sessionId(), view.draftRevision(), operation, action);
        var ticket = operations.track(view.sessionId(), operation, view.draftRevision());
        pending = new Pending(ticket, payload, state.generation(), System.nanoTime() + RETRY_NANOS);
        ClientPlayNetworking.send(payload);
    }

    static Overlay overlay(Minecraft client, CameraRenderState camera) {
        if (!active(client) || ClientPathSource.source(ClientMapEditorState.view()) == null) return null;
        var direction = new Vector3f(0, 0, -1).rotate(camera.orientation).normalize();
        double tolerance = 2.0 * PICK_RADIUS_PIXELS / (Math.max(1, client.getWindow().getHeight()) * camera.projectionMatrix.m11());
        var ray = new PathEditorPicker.Ray(camera.pos, new Vec3(direction.x, direction.y, direction.z), Math.clamp(tolerance, 0.001, 0.05));
        Predicate<Vec3> supported = feet -> !invalidBoundary && PathPointPlacement.supported(client.level, boundary, vertical, feet);
        var compiled = preview.installed() ? preview : null;
        var hit = state.placing() ? PathEditorPicker.pickTerrain(client.level, ray, supported)
            : PathEditorPicker.pick(client.level, sourceGeometry, compiled == null ? null : compiled::query, ray, supported);
        state.renderHit(hit);
        var end = switch (hit) {
            case PathEditorHit.Point point -> sourceGeometry.points().get(point.id());
            case PathEditorHit.Terrain terrain when state.placing() -> PathEditorGeometry.onSurface(terrain.feet());
            default -> ray.at(3);
        };
        return new Overlay(sourceGeometry, compiled, state.source(), state.splitLink(), hit, end);
    }
}
