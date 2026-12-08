package net.methanium.veiled.map.authoring;

import java.util.ArrayDeque;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.infrastructure.world.WorldWorkBudget;
import net.methanium.veiled.map.authoring.capture.CartographyBlockColorSampler;
import net.methanium.veiled.map.cartography.editing.CartographyEdits;
import net.methanium.veiled.map.cartography.editing.CartographyPaintSource;
import net.methanium.veiled.map.cartography.model.MapPage;
import net.methanium.veiled.map.cartography.model.MapPoint;
import net.methanium.veiled.map.cartography.model.MapProjection;
import net.methanium.veiled.map.cartography.raster.ColoredPixelStroke;
import net.methanium.veiled.map.cartography.raster.PixelSpan;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;
import net.methanium.veiled.map.cartography.validation.CartographyValidator;
import net.methanium.veiled.map.runtime.EditorRuntimeRegistry;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.methanium.veiled.network.payload.cartography.WorldBrushStatePayload;
import net.methanium.veiled.server.diagnostic.FailureCauses;
import net.methanium.veiled.server.runtime.VeiledOperationException;
import net.methanium.veiled.server.runtime.VeiledPermissions;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSetActionBarTextPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;

/** Temporary traces never mutate the document until an explicitly authorized finish. */
final class WorldBrushController {
    private static final int MAX_QUEUED_SEGMENTS = 32;
    record Finish(UUID id) {}

    record RecordedStroke(String pageId, ColoredPixelStroke stroke) {
        MapEditorAction.PaintMapPixels paint(Runnable checkpoint) {
            return new MapEditorAction.PaintMapPixels(pageId, stroke.spans(CartographyLimits.PIXEL_SPANS, checkpoint));
        }
    }

    private record BrushSample(double feetY, MapPoint mapPoint) {}
    private record Segment(BrushSample from, BrushSample to) {}

    private static final class Trace {
        final ServerPlayer player;
        final MapEditorSession session;
        final RuntimeMap runtime;
        final String pageId, title;
        final MapProjection projection;
        final MapEditorAction.StartWorldBrush settings;
        final ColoredPixelStroke stroke;
        final CartographyBlockColorSampler.Read terrain;
        final long revision, geometryRevision;
        final ArrayDeque<Segment> segments = new ArrayDeque<>();
        BrushSample first, last;
        ColoredPixelStroke.Segment traversal;
        CartographyBlockColorSampler.Sample sample;
        boolean recording = true;
        Finish pendingFinish;
        List<PixelSpan> preview = List.of();
        boolean workerReading;
        int samples;

        Trace(ServerPlayer player, MapEditorSession session, MapPage page, MapEditorAction.StartWorldBrush settings,
                CartographyBlockColorSampler.Read terrain, long geometryRevision) {
            this.player = player;
            this.session = session;
            runtime = session.workspace().runtime();
            pageId = page.id();
            title = page.displayName();
            projection = page.projection();
            this.settings = settings;
            this.terrain = terrain;
            this.geometryRevision = geometryRevision;
            revision = session.document().draftRevision();
            stroke = new ColoredPixelStroke(page.width(), page.height(), settings.diameter());
        }
    }

    private final EditorRuntimeRegistry editorWorlds;
    private final CartographyBlockColorSampler sampler;
    private final Map<UUID, Trace> traces = new LinkedHashMap<>();
    private int firstTrace;

    WorldBrushController(EditorRuntimeRegistry editorWorlds, CartographyBlockColorSampler sampler) {
        this.editorWorlds = editorWorlds;
        this.sampler = sampler;
    }

    void start(ServerPlayer player, MapEditorSession session, MapEditorAction.StartWorldBrush settings) {
        if (traces.containsKey(player.getUUID())) throw new IllegalArgumentException("Finish or discard the active world brush first");
        if (settings.source() == CartographyPaintSource.MANUAL && settings.color() >>> 24 != 255 || settings.minY() > settings.maxY())
            throw new IllegalArgumentException("Invalid world brush settings");
        var book = session.document().draft().cartography();
        if (book == null) throw CartographyValidator.invalid("pages");
        var page = CartographyEdits.requirePage(book, settings.pageId());
        var runtime = editorWorlds.requireCurrent(player);
        var terrain = settings.source() == CartographyPaintSource.MANUAL ? null : sampler.begin(runtime.level());
        var trace = new Trace(player, session, page, settings, terrain, editorWorlds.geometryRevision(runtime));
        recordPoint(player, trace);
        traces.put(player.getUUID(), trace);
        publish(player, trace);
    }

    void clear(UUID player) { traces.remove(player); }

    void suspend(ServerPlayer player) {
        var trace = traces.get(player.getUUID());
        if (trace != null) {
            trace.recording = false;
            publish(player, trace);
        }
    }

    void control(ServerPlayer player, MapEditorSession session, MapEditorAction.ControlWorldBrush.Command command,
            Consumer<Finish> cancelFinish) {
        var trace = requireTrace(player, session);
        switch (command) {
            case PAUSE -> trace.recording = false;
            case CONTINUE -> {
                if (trace.pendingFinish != null) throw new IllegalArgumentException("The brush finish is pending");
                requireUnchanged(trace);
                if (trace.segments.size() >= MAX_QUEUED_SEGMENTS)
                    throw VeiledOperationException.translated("screen.veiled.cartography.worker_busy");
                if (trace.terrain != null) trace.terrain.resumeSampling();
                trace.recording = true;
                trace.last = null;
            }
            case DISCARD -> {
                traces.remove(player.getUUID());
                if (trace.pendingFinish != null) cancelFinish.accept(trace.pendingFinish);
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
        requireUnchanged(trace);
        if (command == MapEditorAction.ControlWorldBrush.Command.CLOSE) {
            if (!trace.settings.outline()) throw new IllegalArgumentException("Only outline recordings can be closed");
            if (trace.first != null && trace.last != null) {
                if (trace.terrain != null) trace.terrain.resumeSampling();
                trace.segments.addLast(new Segment(trace.last, trace.first));
            }
        }
        trace.recording = false;
        trace.pendingFinish = new Finish(UUID.randomUUID());
        return trace.pendingFinish;
    }

    RecordedStroke advanceFinish(ServerPlayer player, Finish finish, WorldWorkBudget budget) {
        if (!owns(player, finish)) throw stale();
        var trace = traces.get(player.getUUID());
        try {
            if (!advance(trace, budget) || trace.terrain != null && !trace.terrain.validate(budget)) return null;
            trace.workerReading = true;
            return new RecordedStroke(trace.pageId, trace.stroke);
        } catch (RuntimeException failure) {
            finish(player, finish);
            throw failure;
        }
    }

    boolean owns(ServerPlayer player, Finish finish) {
        var trace = traces.get(player.getUUID());
        return trace != null && trace.player == player && finish.equals(trace.pendingFinish) && unchanged(trace);
    }

    void finish(ServerPlayer player, Finish finish) {
        var trace = traces.get(player.getUUID());
        if (trace != null && trace.player == player && finish.equals(trace.pendingFinish)) {
            traces.remove(player.getUUID());
            if (connected(player)) publishEmpty(player, trace.session.sessionId());
        }
    }

    void fail(ServerPlayer player, Finish finish) {
        if (owns(player, finish)) {
            var trace = traces.get(player.getUUID());
            trace.pendingFinish = null;
            trace.workerReading = false;
        }
    }

    void record(ServerPlayer player, MapEditorSession session) {
        var trace = traces.get(player.getUUID());
        if (trace == null) return;
        if (!current(player, session, trace)) {
            clear(player.getUUID());
            if (trace.player == player && connected(player)) publishEmpty(player, session.sessionId());
            return;
        }
        if (!unchanged(trace)) {
            discard(trace, stale());
            return;
        }
        if (session.workspace().state() == MapEditorWorkspace.State.SAVING) trace.recording = false;
        if (trace.recording) {
            try {
                recordPoint(player, trace);
            } catch (RuntimeException failure) {
                trace.recording = false;
                notifyFailure(player, failure);
            }
        }
        if (player.level().getServer().getTickCount() % 10 == 0) {
            publish(player, trace);
            player.connection.send(new ClientboundSetActionBarTextPacket(Component.translatable(
                trace.recording ? "screen.veiled.cartography.brush_recording" : "screen.veiled.cartography.brush_paused", trace.title, trace.stroke.size())));
        }
    }

    void advance(WorldWorkBudget budget) {
        var ordered = List.copyOf(traces.values());
        if (ordered.isEmpty()) return;
        firstTrace = Math.floorMod(firstTrace, ordered.size());
        for (int i = 0; i < ordered.size() && budget.canProbe(); i++) {
            var trace = ordered.get(firstTrace);
            firstTrace = (firstTrace + 1) % ordered.size();
            if (trace.pendingFinish != null || trace.segments.isEmpty() || trace.session.workspace().state() == MapEditorWorkspace.State.SAVING)
                continue;
            try {
                if (!current(trace.player, trace.session, trace) || !unchanged(trace)) throw stale();
                advance(trace, budget);
            } catch (RuntimeException failure) {
                discard(trace, failure);
            }
        }
    }

    private boolean advance(Trace trace, WorldWorkBudget budget) {
        while (!trace.segments.isEmpty()) {
            var segment = trace.segments.getFirst();
            if (trace.traversal == null) {
                if (!budget.tryProbe()) return false;
                trace.traversal = trace.stroke.begin(segment.from().mapPoint(), segment.to().mapPoint());
            }
            if (!trace.traversal.advance(budget::tryProbe, (x, y, t) -> sample(trace, segment, x, y, t, budget))) return false;
            trace.traversal = null;
            trace.segments.removeFirst();
        }
        return true;
    }

    private static Integer sample(Trace trace, Segment segment, int x, int y, double t, WorldWorkBudget budget) {
        if (trace.terrain == null) return trace.settings.color();
        if (trace.sample == null) {
            var world = trace.projection.unproject(new MapPoint(x + 0.5, y + 0.5));
            if (!Double.isFinite(world.x()) || !Double.isFinite(world.z()))
                throw new IllegalArgumentException("Invalid projected terrain position");
            trace.sample = switch (trace.settings.source()) {
                case SURFACE -> trace.terrain.surface(Mth.floor(world.x()), Mth.floor(world.z()));
                case BELOW_PLAYER -> trace.terrain.below(world.x(),
                    segment.from().feetY() + (segment.to().feetY() - segment.from().feetY()) * t, world.z());
                case MANUAL -> throw new IllegalStateException("Manual brush has a terrain sampler");
            };
        }
        if (!trace.sample.advance(budget)) return null;
        int color = trace.sample.color();
        trace.sample = null;
        return color;
    }

    private static void recordPoint(ServerPlayer player, Trace trace) {
        if (trace.settings.restrictY() && (player.getY() < trace.settings.minY() || player.getY() > trace.settings.maxY())) {
            trace.last = null;
            return;
        }
        var point = trace.projection.project(player.getX(), player.getZ());
        if (trace.last != null && Math.floor(trace.last.mapPoint().x()) == Math.floor(point.x())
                && Math.floor(trace.last.mapPoint().y()) == Math.floor(point.y())) return;
        if (trace.segments.size() >= MAX_QUEUED_SEGMENTS) {
            trace.recording = false;
            publish(player, trace);
            return;
        }
        if (++trace.samples > 12000) throw new IllegalArgumentException("World brush sample limit reached. Finish or discard the trace.");
        var sample = new BrushSample(player.getBoundingBox().minY, point);
        trace.segments.addLast(new Segment(trace.last == null ? sample : trace.last, sample));
        if (trace.first == null) trace.first = sample;
        trace.last = sample;
    }

    private Trace requireTrace(ServerPlayer player, MapEditorSession session) {
        var trace = traces.get(player.getUUID());
        if (trace == null || trace.player != player || trace.session != session)
            throw new IllegalArgumentException("No world brush trace in this session");
        return trace;
    }

    private void requireUnchanged(Trace trace) {
        if (!unchanged(trace)) throw new IllegalArgumentException("The map changed during recording. Discard the trace and record again to avoid overwriting another edit.");
    }

    private boolean unchanged(Trace trace) {
        return trace.session.document().draftRevision() == trace.revision
            && (trace.terrain == null || editorWorlds.geometryRevision(trace.runtime) == trace.geometryRevision);
    }

    private static boolean current(ServerPlayer player, MapEditorSession session, Trace trace) {
        var state = session.workspace().state();
        return trace.player == player && trace.session == session && session.workspace().runtime() == trace.runtime
            && (state == MapEditorWorkspace.State.READY || state == MapEditorWorkspace.State.SAVING)
            && player.level() == trace.runtime.level() && connected(player)
            && VeiledPermissions.canAdminister(player.createCommandSourceStack());
    }

    private void discard(Trace trace, RuntimeException failure) {
        traces.remove(trace.player.getUUID(), trace);
        if (connected(trace.player)) {
            publishEmpty(trace.player, trace.session.sessionId());
            notifyFailure(trace.player, failure);
        }
    }

    private static boolean connected(ServerPlayer player) {
        return player.level().getServer().getPlayerList().getPlayer(player.getUUID()) == player && !player.isRemoved();
    }

    private static VeiledOperationException stale() {
        return VeiledOperationException.translated("error.veiled.map.editor_action_stale");
    }

    private static void notifyFailure(ServerPlayer player, RuntimeException failure) {
        var cause = FailureCauses.unwrap(failure);
        player.sendSystemMessage(cause instanceof VeiledOperationException operation
            ? operation.messages().getFirst() : Component.literal(cause.getMessage()));
    }

    private static void publish(ServerPlayer player, Trace trace) {
        if (!trace.workerReading) trace.preview = trace.stroke.spans(WorldBrushStatePayload.PREVIEW_SPANS);
        ServerPlayNetworking.send(player, new WorldBrushStatePayload(trace.session.sessionId(), trace.pageId, trace.recording,
            trace.settings.outline(), trace.stroke.size(), trace.preview));
    }

    private static void publishEmpty(ServerPlayer player, UUID session) {
        ServerPlayNetworking.send(player, new WorldBrushStatePayload(session, "", false, false, 0, List.of()));
    }
}
