package net.methanium.veiled.client.navigation;

import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.buffers.Std140SizeCalculator;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.IndexType;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.FabricRenderState;
import net.fabricmc.fabric.api.client.rendering.v1.RenderStateDataKey;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionEvents;
import net.fabricmc.fabric.api.resource.ResourceManagerHelper;
import net.fabricmc.fabric.api.resource.SimpleSynchronousResourceReloadListener;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.client.boundary.BoundaryCrossings;
import net.methanium.veiled.client.boundary.BoundaryRenderer;
import net.methanium.veiled.client.boundary.DestinationRingView;
import net.methanium.veiled.client.photography.CapturePurpose;
import net.methanium.veiled.client.presentation.GuidanceAppearance;
import net.methanium.veiled.client.session.ClientSpatialState;
import net.methanium.veiled.infrastructure.navigation.display.DisplayTerrain;
import net.methanium.veiled.infrastructure.navigation.display.GuidanceLine;
import net.methanium.veiled.spatial.navigation.NavigationMovementProfile;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.DynamicGpuDataStorage;
import net.minecraft.client.renderer.DynamicGpuDataStorageMapped;
import net.minecraft.client.renderer.oit.OitStage;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.ARGB;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.lwjgl.system.MemoryUtil;

/** Draws the guidance line one leg at a time. Every leg is the same quad, turned towards the camera in the shader. */
public final class NavigationSurfaceRenderer {
    private static final RenderStateDataKey<Frame> FRAME = RenderStateDataKey.create(() -> "veiled navigation frame");
    private static final int INFO_SIZE = new Std140SizeCalculator().putVec4().putVec4().putVec4()
        .putVec4().putVec4().putVec4().get();
    private static final double SHORTEST_LEG = 1e-4;
    // Points where the line is at least this faded in count as visible.
    private static final double SEEN = .3;
    private static final GuidanceAnchor anchor = new GuidanceAnchor();
    private static final DestinationHandover handover = new DestinationHandover();
    private static final GuidanceTransition transition = new GuidanceTransition();
    private static final GuidanceTrail trail = new GuidanceTrail();
    private static final GuidanceArrow arrow = new GuidanceArrow();
    private static long updatedAt, anchorRevision;
    private static LocalPlayer anchorPlayer;
    private static ClientLevel anchorLevel;
    private static long resources;
    private static CompletableFuture<Void> shutdown;
    private static boolean stopping;
    private static GpuBuffer vertices, indices;
    private static DynamicGpuDataStorageMapped<DrawInfo> uniforms;
    private static Frame preparedFrame;
    private static List<PreparedDraw> prepared = List.of();
    private static String routeStatus = "no route";

    private record Frame(long resources, NavigationPathRenderer.Accepted route, int tint,
                         Vec3 camera, Vec3 player, double hidden, double visibility, double opacity, List<Draw> draws,
                         List<GuidanceTrail.Particle> particles) {}

    /** A straight leg. {@code along} is its place along the whole line and {@code travelled} its line distance from the player. */
    record Leg(Vec3 from, Vec3 to, double along, double travelled, double visibleFrom) {
        Vec3 delta() { return to.subtract(from); }
    }

    private record Draw(Leg leg, Vec3 startJoin, Vec3 endJoin, double cameraDistanceSquared) {}

    private record DrawInfo(Vector4f tint, float visibility, Vector3f player, float hidden,
                            Vector3f delta, float travelled, float from, Vector3f startJoin, Vector3f endJoin)
            implements DynamicGpuDataStorage.DynamicGpuData {
        @Override
        public void write(ByteBuffer bytes) {
            Std140Builder.intoBuffer(bytes).putVec4(tint)
                .putVec4(player.x, player.y, player.z, hidden)
                .putVec4(delta.x, delta.y, delta.z, travelled)
                .putVec4(from, (float) GuidanceLine.HALF_WIDTH, (float) NavigationMovementProfile.BODY_HEIGHT, visibility)
                .putVec4(startJoin.x, startJoin.y, startJoin.z, 0)
                .putVec4(endJoin.x, endJoin.y, endJoin.z, 0);
        }
    }

    private record PreparedDraw(GpuBufferSlice transform, GpuBufferSlice info) {}

    public record Diagnostics(int drawRanges, String route, String destination, int particles, boolean arrow, double handover) {}

    private record Surroundings(LocalPlayer player, ClientDisplayTerrain live, DisplayTerrain checks) implements GuidanceAnchor.Surroundings {
        @Override public boolean open(Vec3 from, Vec3 to) { return live.open(from, to); }

        @Override public Vec3 raised(Vec3 ground) {
            return ground.add(0, GuidanceLine.clearHeight(ground, ground, live), 0);
        }

        @Override public boolean visible(Vec3 from, Vec3 to) {
            return player.level().clip(new ClipContext(from, to, ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, player))
                .getType() == HitResult.Type.MISS;
        }

        @Override public boolean walkable(Vec3 from, Vec3 to) { return checks.walkable(from, to); }
    }

    private NavigationSurfaceRenderer() {}

    public static void register() {
        NavigationSurfaceMaterial.PIPELINES.register();
        GuidanceTrail.PIPELINES.register();
        arrow.register();
        LevelExtractionEvents.END_EXTRACTION.register(context -> {
            var purpose = CapturePurpose.of(context.levelState());
            var frame = extractFrame(context, purpose);
            if (frame == null) BoundaryRenderer.extract(context, purpose, 0, List.of());
            ((FabricRenderState) context.levelState()).setData(FRAME, frame);
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            NavigationPathRenderer.clear();
            anchorPlayer = null;
            anchorLevel = null;
            stopCues();
            prepared = List.of();
            trail.clear();
        });
        ResourceManagerHelper.get(PackType.CLIENT_RESOURCES).registerReloadListener(new SimpleSynchronousResourceReloadListener() {
            @Override
            public Identifier getFabricId() { return Veiled.id("navigation_surfaces"); }

            @Override
            public void onResourceManagerReload(ResourceManager manager) {
                Minecraft.getInstance().execute(() -> {
                    ClientNavigationService.reloadSettings();
                    resources++;
                    prepared = List.of();
                });
            }
        });
    }

    private static void stopCues() {
        handover.reset();
        transition.reset();
        trail.reset();
        arrow.clear();
    }

    static CompletableFuture<Void> shutdown() {
        if (shutdown != null) return shutdown.copy();
        stopping = true;
        prepared = List.of();
        trail.close();
        shutdown = new CompletableFuture<>();
        try {
            if (uniforms != null) {
                uniforms.close();
                uniforms = null;
            }
            if (vertices == null) shutdown.complete(null);
            else RenderSystem.queueFencedTask(() -> {
                try {
                    vertices.close();
                    if (indices != null) indices.close();
                    shutdown.complete(null);
                } catch (RuntimeException | Error failure) { shutdown.completeExceptionally(failure); }
            });
        } catch (RuntimeException | Error failure) { shutdown.completeExceptionally(failure); }
        return shutdown.copy();
    }

    public static Diagnostics diagnostics() {
        boolean destination = BoundaryRenderer.destinationPrepared();
        return new Diagnostics(prepared.size() + (destination ? 1 : 0), routeStatus,
            destination ? "visible" : "no visible destination", trail.count(), arrow.shown(), Math.round(handover.progress() * 100) / 100.);
    }

    private static Frame extractFrame(LevelExtractionContext context, CapturePurpose purpose) {
        if (stopping) return null;
        var client = Minecraft.getInstance();
        var level = context.level();
        var player = client.player;
        if (player == null || player.isSpectator() || client.level != level) {
            routeStatus = "invalid view context";
            stopCues();
            return null;
        }

        if (purpose.omitsGuidance()) {
            routeStatus = "capture";
            return null;
        }

        var accepted = NavigationPathRenderer.route(level, level.dimension().identifier().toString(), player.position());
        var display = accepted == null || accepted.arrived() ? null : NavigationPathRenderer.display();
        if (display == null || display.raised().line().knots().size() < 2) {
            routeStatus = accepted == null ? "no valid route" : accepted.arrived() ? "arrived" : "pending line";
            stopCues();
            return null;
        }

        long revision = NavigationPathRenderer.anchorRevision();
        if (anchorPlayer != player || anchorLevel != level || anchorRevision != revision) {
            anchor.snap();
            stopCues();
            anchorPlayer = player;
            anchorLevel = level;
            anchorRevision = revision;
            updatedAt = 0;
        }
        var feet = player.getPosition(client.getDeltaTracker().getGameTimeDeltaPartialTick(true));
        var live = new ClientDisplayTerrain(level);
        long now = System.nanoTime();
        double elapsed = updatedAt == 0 ? 0 : Math.min((now - updatedAt) / 1e9, .25);
        var destination = ClientSpatialState.target().destination();
        double remaining = display.raised().line().knots().getLast().distance() - display.progress();
        var end = display.raised().line().knots().getLast().ground();
        if (!destination.contains(end.x, end.y, end.z)) remaining = Double.POSITIVE_INFINITY;
        anchor.update(elapsed,
            new GuidanceAnchor.Guide(display.raised().line(), display.progress()),
            new GuidanceAnchor.Pose(feet, feet.add(0, player.getEyeHeight(), 0),
                player.onGround() || player.onClimbable() || player.isInWater() || player.getAbilities().flying),
            new Surroundings(player, live, live.checks(display.raised().boundary(), display.raised().field())));
        updatedAt = now;

        var camera = context.levelState().cameraRenderState;
        double visibility = ClientNavigationService.settings().visibilityDistance();
        double transitionRange = visibility + GuidanceTransition.FADE_MARGIN;
        var legs = legs(display.raised().line(), feet, transitionRange);
        var drawn = transition.update(elapsed, display.raised().line(), legs, transitionRange);
        BoundaryRenderer.extract(context, purpose, drawn.isEmpty() ? 0 : visibility, drawn.stream().map(leg ->
            new BoundaryCrossings.Segment(leg.from(), leg.to(), (point, along) ->
                along < leg.visibleFrom() ? 0 : shown(leg, along, point, feet, visibility))).toList());
        handover.update(elapsed, remaining, () -> DestinationRingView.of(context.levelState(), player));
        double opacity = 1 - handover.progress();
        BoundaryRenderer.fadeMovementCrossings(context.levelState(), opacity);
        lookFor(legs, elapsed, feet, visibility, opacity,
            new Vec3(destination.anchor().x(), destination.anchor().y() + .5, destination.anchor().z()), camera,
            point -> level.clip(new ClipContext(camera.pos, point, ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, player))
                .getType() == HitResult.Type.MISS);

        legs = drawn;
        var draws = new ArrayList<Draw>();
        boolean inRange = false;
        for (int i = 0; i < legs.size() && opacity > 0; i++) {
            var leg = legs.get(i);
            var bounds = new AABB(leg.from(), leg.to()).inflate(GuidanceLine.HALF_WIDTH);
            double bodyY = Math.clamp(bounds.getCenter().y, feet.y, feet.y + NavigationMovementProfile.BODY_HEIGHT);
            if (bounds.distanceToSqr(new Vec3(feet.x, bodyY, feet.z)) > visibility * visibility) continue;
            if (leg.travelled() >= visibility) continue;
            inRange = true;
            if (camera.cullFrustum != null && !camera.cullFrustum.isVisible(bounds)) continue;
            var before = i == 0 ? null : legs.get(i - 1).delta();
            var after = i == legs.size() - 1 ? null : legs.get(i + 1).delta();
            draws.add(new Draw(leg, join(leg.from().subtract(camera.pos), before, leg.delta()),
                join(leg.to().subtract(camera.pos), leg.delta(), after).scale(-1), camera.pos.distanceToSqr(bounds.getCenter())));
        }
        draws.sort(Comparator.comparingDouble(Draw::cameraDistanceSquared).reversed());
        routeStatus = opacity == 0 ? "handed over" : !draws.isEmpty() ? "visible" : inRange ? "culled" : "distance clipped";

        var settings = GuidanceAppearance.SETTINGS;
        var particles = trail.update(elapsed, transition, legs, feet, anchor.hidden(), visibility, settings.reducedMotion(), client.options.particles().get());
        return new Frame(resources, accepted, settings.tintRgb(), camera.pos, feet, anchor.hidden(), visibility, opacity,
            List.copyOf(draws), particles);
    }

    /** Tells the arrow which guidance the player could see from here, and where the route goes next. */
    private static void lookFor(List<Leg> legs, double elapsed, Vec3 feet, double visibility, double opacity, Vec3 destination,
            CameraRenderState camera, Predicate<Vec3> unobstructed) {
        var points = new ArrayList<Vec3>();
        Vec3 corner = null;
        if (opacity > SEEN) {
            for (var leg : legs) {
                var delta = leg.delta();
                double length = delta.length();
                double end = Math.min(length, visibility - leg.travelled());
                double start = Math.max(0, leg.visibleFrom());
                if (end <= start) continue;
                for (double at = start; ; at = Math.min(at + .5, end)) {
                    var point = leg.from().add(delta.scale(at / length));
                    if (opacity * shown(leg, at, point, feet, visibility) > SEEN) {
                        points.add(point);
                        if (corner == null) corner = leg.to();
                    }
                    if (at >= end) break;
                }
            }
        } else corner = destination;
        if (1 - opacity > SEEN) {
            points.addAll(handover.ringPoints());
            if (corner == null) corner = destination;
        }
        arrow.update(elapsed, points, corner, camera, unobstructed);
    }

    /** How much of the line's own fade is left this many blocks into a leg. */
    private static double shown(Leg leg, double along, Vec3 point, Vec3 feet, double visibility) {
        double hidden = anchor.hidden(), distance = GuidanceAnchor.bodyDistance(point, feet);
        double near = GuidanceAppearance.smoothstep(hidden, hidden * GuidanceAnchor.FADE, distance);
        return near * (1 - GuidanceAppearance.smoothstep(.75 * visibility, visibility, Math.max(distance, leg.travelled() + along)));
    }

    /** The moving leg from the anchor, then the fixed line from where it joins. */
    private static List<Leg> legs(GuidanceLine line, Vec3 feet, double visibility) {
        var legs = new ArrayList<Leg>();
        var join = line.at(anchor.aim());
        var start = anchor.start();
        double travelled;
        if (start == null) travelled = join.point().distanceTo(feet);
        else {
            double length = start.distanceTo(join.point());
            // The part behind the player only shows where they came from.
            double passed = length * GuidanceLine.fraction(start, join.point(), feet.add(0, GuidanceLine.HEIGHT, 0));
            if (length > SHORTEST_LEG) legs.add(new Leg(start, join.point(), join.along() - length, -passed, passed));
            travelled = length - passed;
        }

        var from = join;
        for (int i = line.after(join.distance()); travelled < visibility; i++) {
            var to = line.knots().get(i);
            double length = from.point().distanceTo(to.point());
            if (length > SHORTEST_LEG)
                legs.add(new Leg(from.point(), to.point(), from.along(), travelled, Double.NEGATIVE_INFINITY));
            travelled += length;
            from = to;
            if (i == line.knots().size() - 1) break;
        }
        return legs;
    }

    /** Splits a corner where both legs look equally close, so they neither overlap nor leave a gap on screen. */
    private static Vec3 join(Vec3 corner, Vec3 before, Vec3 after) {
        if (before == null || after == null) return Vec3.ZERO;
        var view = corner.normalize();
        var split = acrossView(before, view).add(acrossView(after, view));
        // A line that folds back over itself on screen has no side to split on.
        return split.lengthSqr() < .15 ? Vec3.ZERO : split;
    }

    private static Vec3 acrossView(Vec3 direction, Vec3 view) {
        return direction.subtract(view.scale(direction.dot(view))).normalize();
    }

    public static void prepare(LevelRenderState state) {
        var frame = ((FabricRenderState) state).getData(FRAME);
        // Each level view completes its translucent passes before the next preparation on the render thread.
        prepared = List.of();
        trail.clear();
        preparedFrame = frame;
        if (uniforms != null) uniforms.endFrame();
        if (stopping || frame == null || frame.resources != resources) return;
        Matrix4f modelView = RenderSystem.getModelViewMatrixCopy();
        trail.prepare(frame.particles, frame.camera, frame.tint, frame.opacity, modelView);
        if (frame.draws.isEmpty()) return;

        if (uniforms == null)
            uniforms = new DynamicGpuDataStorageMapped<>("Veiled navigation uniforms", INFO_SIZE, GpuBuffer.USAGE_UNIFORM, 32);
        if (vertices == null) uploadQuad();

        var next = new ArrayList<PreparedDraw>();
        var color = new Vector4f(ARGB.red(frame.tint) / 255f, ARGB.green(frame.tint) / 255f, ARGB.blue(frame.tint) / 255f, (float) frame.opacity);
        for (var draw : frame.draws) {
            var leg = draw.leg;
            var transform = RenderSystem.getDynamicUniforms().writeTransform(modelView, new Vector4f(1, 1, 1, 1),
                leg.from.subtract(frame.camera).toVector3f(), new Matrix4f());
            var delta = leg.delta();
            next.add(new PreparedDraw(transform, uniforms.writeData(new DrawInfo(color, (float) frame.visibility,
                frame.player.subtract(leg.from).toVector3f(), (float) frame.hidden, delta.toVector3f(), (float) leg.travelled,
                (float) leg.visibleFrom, draw.startJoin.toVector3f(), draw.endJoin.toVector3f()))));
        }
        prepared = List.copyOf(next);
    }

    private static void uploadQuad() {
        var device = RenderSystem.getDevice();
        var bytes = MemoryUtil.memAlloc(4 * DefaultVertexFormat.POSITION.getVertexSize());
        try {
            for (int corner = 0; corner < 4; corner++) {
                int end = corner >> 1, side = corner & 1;
                bytes.putFloat(end).putFloat(0).putFloat(2 * side - 1);
            }
            vertices = device.createBuffer(() -> "Veiled guidance leg vertices", GpuBuffer.USAGE_VERTEX, bytes.flip());
            bytes.clear();
            for (int index : new int[] {0, 1, 2, 1, 3, 2}) bytes.putInt(index);
            indices = device.createBuffer(() -> "Veiled guidance leg indices", GpuBuffer.USAGE_INDEX, bytes.flip());
        } finally {
            MemoryUtil.memFree(bytes);
        }
    }

    public static void render(RenderPass pass) {
        draw(pass, NavigationSurfaceMaterial.PIPELINES.classic(), null);
        trail.draw(pass, GuidanceTrail.PIPELINES.classic(), null);
    }

    public static void renderTemporal(RenderPass pass, GpuBuffer temporal, boolean mask) {
        var pipeline = mask ? NavigationSurfaceMaterial.PIPELINES.reactiveMask() : NavigationSurfaceMaterial.PIPELINES.temporal();
        draw(pass, pipeline, temporal);
        trail.draw(pass, mask ? GuidanceTrail.PIPELINES.reactiveMask() : GuidanceTrail.PIPELINES.temporal(), temporal);
    }

    public static void renderOit(OitStage stage, RenderPass pass) {
        draw(pass, NavigationSurfaceMaterial.PIPELINES.oit().getPipeline(stage), null);
        trail.draw(pass, GuidanceTrail.PIPELINES.oit().getPipeline(stage), null);
    }

    private static void draw(RenderPass pass, RenderPipeline pipeline, GpuBuffer temporal) {
        if (prepared.isEmpty()) return;
        pass.pushDebugGroup(() -> "Veiled navigation surfaces");
        try {
            RenderSystem.bindDefaultUniforms(pass);
            pass.setPipeline(RenderSystem.getCompiledPipeline(pipeline));
            if (temporal != null) pass.setUniform("TemporalFrameInfo", temporal);
            pass.setVertexBuffer(0, vertices.slice());
            pass.setIndexBuffer(indices, IndexType.INT);
            for (var draw : prepared) {
                pass.setUniform("DynamicTransforms", draw.transform);
                pass.setUniform("NavigationInfo", draw.info);
                pass.drawIndexed(6, 1, 0, 0, 0);
            }
            var route = preparedFrame.route;
            if (pipeline != NavigationSurfaceMaterial.PIPELINES.reactiveMask() && route.displayed())
                NavigationPathRenderer.routeDrawn(route.context(), route.generation());
        } finally {
            pass.popDebugGroup();
        }
    }
}
