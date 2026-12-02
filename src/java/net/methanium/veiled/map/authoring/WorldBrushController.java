package net.methanium.veiled.map.authoring;

import net.methanium.veiled.map.cartography.editing.*;
import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.map.cartography.validation.*;

import net.methanium.veiled.server.runtime.*;

import net.methanium.veiled.map.authoring.capture.CartographyBlockColorSampler;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.methanium.veiled.map.cartography.raster.ColoredPixelStroke;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.network.payload.cartography.WorldBrushStatePayload;
import net.methanium.veiled.server.runtime.VeiledPermissions;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

/** Temporary traces never mutate the document until an explicitly authorized finish. */
final class WorldBrushController {
    record Finish(UUID id, MapEditorAction.PaintMapPixels paint) {}

    private record BrushSample(double worldX, double feetY, double worldZ, MapPoint mapPoint) {}
    private static final class Trace {
        final UUID session;
        final MapPage page;
        final MapEditorAction.StartWorldBrush settings;
        final ColoredPixelStroke stroke;
        final CartographyBlockColorSampler sampler = new CartographyBlockColorSampler();
        final long revision;
        BrushSample first, last;
        boolean recording = true;
        UUID pendingFinish;
        int samples;
        Trace(MapEditorSession session, MapPage page, MapEditorAction.StartWorldBrush settings) {
            this.session = session.sessionId(); this.page = page; this.settings = settings;
            revision = session.document().draftRevision();
            stroke = new ColoredPixelStroke(page.width(), page.height(), settings.diameter());
        }
    }
    private final Map<UUID, Trace> traces = new HashMap<>();
    void start(ServerPlayer player, MapEditorSession session, MapEditorAction.StartWorldBrush settings) {
        if (traces.containsKey(player.getUUID())) throw new IllegalArgumentException("Finish or discard the active world brush first");
        if (settings.source() == CartographyPaintSource.MANUAL && settings.color() >>> 24 != 255 || settings.minY() > settings.maxY())
            throw new IllegalArgumentException("Invalid world brush settings");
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
    void control(ServerPlayer player, MapEditorSession session, MapEditorAction.ControlWorldBrush.Command command) {
        var trace = requireTrace(player, session);
        switch (command) {
            case PAUSE -> trace.recording = false;
            case CONTINUE -> {
                if (trace.pendingFinish != null) throw new IllegalArgumentException("The brush finish is pending");
                requireUnchanged(session, trace);
                trace.recording = true;
                trace.last = null;
            }
            case DISCARD -> {
                traces.remove(player.getUUID());
                publishEmpty(player, session.sessionId());
                return;
            }
            case FINISH, CLOSE -> throw new IllegalArgumentException("Brush finish requires a captured edit");
        }
        publish(player, trace);
    }

    Finish captureFinish(ServerPlayer player, MapEditorSession session, MapEditorAction.ControlWorldBrush.Command command) {
        var trace = requireTrace(player, session);
        if (trace.pendingFinish != null) throw new IllegalArgumentException("The brush finish is pending");
        trace.recording = false;
        requireUnchanged(session, trace);
        if (command == MapEditorAction.ControlWorldBrush.Command.CLOSE) {
            if (!trace.settings.outline()) throw new IllegalArgumentException("Only outline recordings can be closed");
            if (trace.first != null && trace.last != null) addSegment(player, trace, trace.last, trace.first);
        }

        var paint = new MapEditorAction.PaintMapPixels(trace.page.id(), trace.stroke.spans(CartographyLimits.PIXEL_SPANS));
        var finish = new Finish(UUID.randomUUID(), paint);
        trace.pendingFinish = finish.id();
        return finish;
    }

    boolean owns(ServerPlayer player, Finish finish) {
        var trace = traces.get(player.getUUID());
        return trace != null && finish.id().equals(trace.pendingFinish);
    }

    void finish(ServerPlayer player, Finish finish) {
        if (owns(player, finish)) {
            var trace = traces.remove(player.getUUID());
            publishEmpty(player, trace.session);
        }
    }

    void fail(ServerPlayer player, Finish finish) {
        if (owns(player, finish)) traces.get(player.getUUID()).pendingFinish = null;
    }

    private Trace requireTrace(ServerPlayer player, MapEditorSession session) {
        var trace = traces.get(player.getUUID());
        if (trace == null || !trace.session.equals(session.sessionId())) throw new IllegalArgumentException("No world brush trace in this session");
        return trace;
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
            catch (RuntimeException failure) {
                trace.recording = false;
                player.sendSystemMessage(failure instanceof net.methanium.veiled.server.runtime.VeiledOperationException operation
                    ? operation.messages().getFirst() : Component.literal(failure.getMessage()));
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
        var sample = new BrushSample(player.getX(), player.getBoundingBox().minY, player.getZ(), trace.page.projection().project(player.getX(), player.getZ()));
        if (trace.last != null && Math.floor(trace.last.mapPoint().x()) == Math.floor(sample.mapPoint().x())
                && Math.floor(trace.last.mapPoint().y()) == Math.floor(sample.mapPoint().y())) return;
        if (++trace.samples > 12000) throw new IllegalArgumentException("World brush sample limit reached. Finish or discard the trace.");
        BrushSample from = trace.last == null ? sample : trace.last;
        addSegment(player, trace, from, sample);
        if (trace.first == null) trace.first = sample;
        trace.last = sample;
    }
    private void addSegment(ServerPlayer player, Trace trace, BrushSample from, BrushSample to) {
        trace.stroke.segment(from.mapPoint(), to.mapPoint(), (cellX, cellY, t) -> {
            var world = trace.page.projection().unproject(new MapPoint(cellX + 0.5, cellY + 0.5));
            return switch (trace.settings.source()) {
                case MANUAL -> trace.settings.color();
                case SURFACE -> trace.sampler.sampleSurface((net.minecraft.server.level.ServerLevel) player.level(),
                    net.minecraft.util.Mth.floor(world.x()), net.minecraft.util.Mth.floor(world.z()));
                case BELOW_PLAYER -> trace.sampler.sampleBelow((net.minecraft.server.level.ServerLevel) player.level(), world.x(),
                    from.feetY() + (to.feetY() - from.feetY()) * t, world.z());
            };
        });
    }
    private void publish(ServerPlayer player, Trace trace) {
        ServerPlayNetworking.send(player, new WorldBrushStatePayload(trace.session, trace.page.id(), trace.recording,
            trace.settings.outline(), trace.stroke.size(), trace.stroke.spans(WorldBrushStatePayload.PREVIEW_SPANS)));
    }
    private void publishEmpty(ServerPlayer player, UUID session) {
        ServerPlayNetworking.send(player, new WorldBrushStatePayload(session, "", false, false, 0, java.util.List.of()));
    }
}
