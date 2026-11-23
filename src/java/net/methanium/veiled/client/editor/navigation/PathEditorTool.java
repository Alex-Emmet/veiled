package net.methanium.veiled.client.editor.navigation;

import java.util.Objects;
import java.util.UUID;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.client.editor.ClientMapEditorState;
import net.methanium.veiled.client.editor.EditorOperationTracker;
import net.methanium.veiled.map.model.geometry.VerticalPlayBounds;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.methanium.veiled.map.navigation.PathPointPlacement;
import net.methanium.veiled.network.payload.cartography.CartographyEditorAckPayload;
import net.methanium.veiled.network.payload.cartography.MapEditorActionPayload;
import net.methanium.veiled.network.view.cartography.MapEditorAreaView;
import net.methanium.veiled.network.view.cartography.MapEditorView;
import net.methanium.veiled.position.boundary.CompiledBoundaryVolume;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

public final class PathEditorTool {
    record Overlay(PathEditorGeometry geometry, UUID source, PathEditorHit hit, Vec3 previewEnd) {}
    private record Pending(EditorOperationTracker.Ticket ticket, MapEditorActionPayload payload, long generation, long retryAt) {}

    private static final PathEditorState state = new PathEditorState();
    private static final EditorOperationTracker operations = new EditorOperationTracker();
    private static final long RETRY_NANOS = 4_000_000_000L;
    private static final int PICK_RADIUS_PIXELS = 7;
    private static PathNetworkDefinition paths = PathNetworkDefinition.EMPTY;
    private static PathEditorGeometry geometry = new PathEditorGeometry(paths);
    private static MapEditorAreaView area;
    private static VerticalPlayBounds vertical;
    private static CompiledBoundaryVolume boundary;
    private static boolean invalidBoundary;
    private static UUID session;
    private static Pending pending;

    private PathEditorTool() {}

    public static boolean enabled() { return state.enabled(); }

    public static void setEnabled(boolean enabled) {
        state.setEnabled(enabled && ClientMapEditorState.view() != null);
        var client = Minecraft.getInstance();
        if (client != null) PathEditorInput.reconcile(client);
    }

    public static void screenOpened() {
        state.cancelLink();
        state.invalidateHover();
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
            PathEditorRenderer.clear();
            pending = null;
            session = incomingSession;
        }

        var incomingPaths = view == null ? PathNetworkDefinition.EMPTY : view.paths();
        if (!paths.equals(incomingPaths)) {
            paths = incomingPaths;
            geometry = new PathEditorGeometry(paths);
            state.reconcile(geometry.points()::containsKey);
        }

        var incomingArea = view == null ? null : view.playArea();
        if (!Objects.equals(area, incomingArea)) {
            state.invalidateHover();
            area = incomingArea;
            boundary = null;
            invalidBoundary = false;
            try {
                boundary = PathPointPlacement.boundary(area == null ? null : area.shape());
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

    public static void acknowledge(CartographyEditorAckPayload ack) {
        operations.acknowledge(ack);
        complete(ClientMapEditorState.view());
    }

    private static void complete(MapEditorView view) {
        if (pending == null) return;
        var status = operations.status(pending.ticket(), view, verified -> true);
        if (status == EditorOperationTracker.Status.PENDING) return;
        if (status == EditorOperationTracker.Status.ACCEPTED)
            state.accepted(pending.payload().action(), pending.generation());
        pending = null;
    }

    public static void tick(Minecraft client) {
        PathEditorInput.reconcile(client);
        if (pending == null || System.nanoTime() < pending.retryAt()) return;
        ClientPlayNetworking.send(pending.payload());
        pending = new Pending(pending.ticket(), pending.payload(), pending.generation(), System.nanoTime() + RETRY_NANOS);
    }

    public static Component hint(Minecraft client) {
        String key = switch (state.hit()) {
            case null -> "aim";
            case PathEditorHit.Point point -> state.source() == null ? "select_point"
                : state.source().equals(point.id()) ? "cancel_selected" : "connect_point";
            case PathEditorHit.Link ignored -> "delete_link";
            case PathEditorHit.Terrain terrain -> terrain.supported() ? "create_point" : "invalid_placement";
            case PathEditorHit.Miss ignored -> state.source() == null ? "aim" : "cancel_link";
        };
        return Component.translatable("hud.veiled.map_editor.paths." + (pending == null ? key : "pending"),
            client.options.keyAttack.getTranslatedKeyMessage(), client.options.keyUse.getTranslatedKeyMessage());
    }

    static void click(Minecraft client, boolean attack) {
        var view = ClientMapEditorState.view();
        if (view == null || !active(client)) return;
        var action = state.click(attack, pending != null || view.saving());
        if (action == null) return;
        var operation = UUID.randomUUID();
        var payload = new MapEditorActionPayload(view.sessionId(), view.draftRevision(), operation, action);
        var ticket = operations.track(view.sessionId(), operation, view.draftRevision());
        pending = new Pending(ticket, payload, state.generation(), System.nanoTime() + RETRY_NANOS);
        ClientPlayNetworking.send(payload);
    }

    static Overlay overlay(Minecraft client, CameraRenderState camera) {
        if (!active(client)) return null;
        var direction = new Vector3f(0, 0, -1).rotate(camera.orientation).normalize();
        double tolerance = 2.0 * PICK_RADIUS_PIXELS / (Math.max(1, client.getWindow().getHeight()) * camera.projectionMatrix.m11());
        var ray = new PathEditorPicker.Ray(camera.pos, new Vec3(direction.x, direction.y, direction.z), Math.clamp(tolerance, 0.001, 0.05));
        var hit = PathEditorPicker.pick(client.level, geometry, ray, feet ->
            !invalidBoundary && PathPointPlacement.supported(client.level, boundary, vertical, feet));
        state.renderHit(hit);
        var end = hit instanceof PathEditorHit.Point point ? geometry.points().get(point.id()) : ray.at(3);
        return new Overlay(geometry, state.source(), hit, end);
    }
}
