package net.methanium.veiled.map;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.map.cartography.*;
import net.methanium.veiled.network.payload.cartography.WorldBrushStatePayload;
import net.methanium.veiled.server.VeiledPermissions;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

/** Temporary traces never mutate the document until an explicitly authorized finish. */
final class WorldBrushController {
    private static final class Trace {
        final UUID session;
        final MapPage page;
        final MapEditorAction.StartWorldBrush settings;
        final PixelStroke stroke;
        final long revision;
        MapPoint first, last;
        boolean recording = true;
        int samples;
        Trace(MapEditorSession session, MapPage page, MapEditorAction.StartWorldBrush settings) {
            this.session = session.sessionId(); this.page = page; this.settings = settings;
            revision = session.document().draftRevision();
            stroke = new PixelStroke(page.width(), page.height(), settings.diameter(), settings.color());
        }
    }
    private final Map<UUID, Trace> traces = new HashMap<>();
    void start(ServerPlayer player, MapEditorSession session, MapEditorAction.StartWorldBrush settings) {
        if (traces.containsKey(player.getUUID())) throw new IllegalArgumentException("Finish or discard the active world brush first");
        if (settings.color() >>> 24 != 255 || settings.minY() > settings.maxY()) throw new IllegalArgumentException("Invalid world brush settings");
        var book = session.document().draft().cartography();
        if (book == null) throw CartographyValidator.invalid("pages");
        var page = CartographyEdits.requirePage(book, settings.pageId());
        var trace = new Trace(session, page, settings); traces.put(player.getUUID(), trace);
        sample(player, trace); publish(player, trace);
    }
    void clear(UUID player) { traces.remove(player); }
    void suspend(ServerPlayer player) {
        var trace = traces.get(player.getUUID());
        if (trace != null) { trace.recording = false; publish(player, trace); }
    }
    void control(ServerPlayer player, MapEditorSession session, MapEditorAction.ControlWorldBrush.Command command,
            java.util.function.Consumer<MapEditorAction.PaintMapPixels> commit) {
        var trace = traces.get(player.getUUID());
        if (trace == null || !trace.session.equals(session.sessionId())) throw new IllegalArgumentException("No world brush trace in this session");
        switch (command) {
            case PAUSE -> trace.recording = false;
            case CONTINUE -> { requireUnchanged(session, trace); trace.recording = true; trace.last = null; }
            case DISCARD -> { traces.remove(player.getUUID()); publishEmpty(player, session.sessionId()); return; }
            case FINISH, CLOSE -> {
                trace.recording = false;
                requireUnchanged(session, trace);
                if (command == MapEditorAction.ControlWorldBrush.Command.CLOSE && !trace.settings.outline())
                    throw new IllegalArgumentException("Only outline recordings can be closed");
                if (command == MapEditorAction.ControlWorldBrush.Command.CLOSE && trace.first != null && trace.last != null) trace.stroke.segment(trace.last, trace.first);
                var spans = trace.stroke.spans(CartographyLimits.PIXEL_SPANS);
                if (!spans.isEmpty()) commit.accept(new MapEditorAction.PaintMapPixels(trace.page.id(), spans));
                traces.remove(player.getUUID()); publishEmpty(player, session.sessionId()); return;
            }
        }
        publish(player, trace);
    }
    private void requireUnchanged(MapEditorSession session, Trace trace) {
        if (session.document().draftRevision() != trace.revision)
            throw new IllegalArgumentException("The map changed during recording. Discard the trace and record again to avoid overwriting another edit.");
    }
    void tick(ServerPlayer player, MapEditorSession session) {
        var trace = traces.get(player.getUUID()); if (trace == null) return;
        if (!trace.session.equals(session.sessionId()) || session.workspace().state() != MapEditorWorkspace.State.READY && session.workspace().state() != MapEditorWorkspace.State.SAVING
                || player.level() != session.workspace().runtime().level() || !VeiledPermissions.canAdminister(player.createCommandSourceStack())) {
            traces.remove(player.getUUID()); publishEmpty(player, session.sessionId()); return;
        }
        if (session.workspace().state() == MapEditorWorkspace.State.SAVING) trace.recording = false;
        if (session.document().draftRevision() != trace.revision) trace.recording = false;
        if (trace.recording) {
            try { sample(player, trace); }
            catch (IllegalArgumentException failure) {
                trace.recording = false;
                player.sendSystemMessage(Component.literal(failure.getMessage()));
            }
        }
        if (player.level().getServer().getTickCount() % 10 == 0) {
            publish(player, trace);
            player.connection.send(new net.minecraft.network.protocol.game.ClientboundSetActionBarTextPacket(Component.translatable(
                trace.recording ? "screen.veiled.cartography.brush_recording" : "screen.veiled.cartography.brush_paused", trace.page.displayName(), trace.stroke.size())));
        }
    }
    private void sample(ServerPlayer player, Trace trace) {
        if (trace.settings.restrictY() && (player.getY() < trace.settings.minY() || player.getY() > trace.settings.maxY())) { trace.last = null; return; }
        var point = trace.page.projection().project(player.getX(), player.getZ());
        if (trace.last != null && Math.floor(trace.last.x()) == Math.floor(point.x()) && Math.floor(trace.last.y()) == Math.floor(point.y())) return;
        if (++trace.samples > 12000) throw new IllegalArgumentException("World brush sample limit reached. Finish or discard the trace.");
        trace.stroke.segment(trace.last == null ? point : trace.last, point);
        if (trace.first == null) trace.first = point;
        trace.last = point;
    }
    private void publish(ServerPlayer player, Trace trace) {
        ServerPlayNetworking.send(player, new WorldBrushStatePayload(trace.session, trace.page.id(), trace.recording,
            trace.settings.outline(), trace.stroke.size(), trace.stroke.spans(WorldBrushStatePayload.PREVIEW_SPANS)));
    }
    private void publishEmpty(ServerPlayer player, UUID session) {
        ServerPlayNetworking.send(player, new WorldBrushStatePayload(session, "", false, false, 0, java.util.List.of()));
    }
}
