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
import java.util.function.IntUnaryOperator;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.FabricRenderState;
import net.fabricmc.fabric.api.client.rendering.v1.RenderStateDataKey;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionEvents;
import net.fabricmc.fabric.api.resource.ResourceManagerHelper;
import net.fabricmc.fabric.api.resource.SimpleSynchronousResourceReloadListener;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.client.boundary.BoundaryRenderer;
import net.methanium.veiled.client.photography.CapturePurpose;
import net.methanium.veiled.client.presentation.GuidanceAppearance;
import net.methanium.veiled.config.model.BoundaryPresentationSettings;
import net.methanium.veiled.infrastructure.navigation.graph.TraversalType;
import net.methanium.veiled.infrastructure.navigation.search.NavigationRoute;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.DynamicGpuDataStorage;
import net.minecraft.client.renderer.DynamicGpuDataStorageMapped;
import net.minecraft.client.renderer.oit.OitStage;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.client.renderer.texture.MipmappedTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.ARGB;
import net.minecraft.util.Util;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.lwjgl.system.MemoryUtil;

public final class NavigationSurfaceRenderer {
    private static final RenderStateDataKey<Frame> FRAME = RenderStateDataKey.create(() -> "veiled navigation frame");
    private static final int INFO_SIZE = new Std140SizeCalculator().putVec4().putVec4().putVec4().putVec4().putVec4().get();
    private static final long GPU_BUDGET = 8 * 1024 * 1024;
    private static final Identifier TEXTURE = Veiled.id("textures/misc/movement_path.png");
    private static final double TILE_LENGTH = RouteSurface.HALF_WIDTH * 2;
    private static final List<RouteSurface.Vertex> CONNECTOR_VERTICES = List.of(
        new RouteSurface.Vertex(new Vec3(0, 0, RouteSurface.HALF_WIDTH), 0, 0),
        new RouteSurface.Vertex(new Vec3(0, 0, -RouteSurface.HALF_WIDTH), 0, 1),
        new RouteSurface.Vertex(new Vec3(1, 0, RouteSurface.HALF_WIDTH), 1, 0),
        new RouteSurface.Vertex(new Vec3(1, 0, -RouteSurface.HALF_WIDTH), 1, 1));
    private static final int[] CONNECTOR_INDICES = {0, 1, 2, 1, 3, 2};
    private static final NavigationSurfaceCache cache = new NavigationSurfaceCache();
    private static long resources;
    private static long uploadedBytes;
    private static int pendingRetirement;
    private static final java.util.Map<Buffers, java.util.concurrent.CompletableFuture<Void>> retiring = new java.util.concurrent.ConcurrentHashMap<>();
    private static java.util.concurrent.CompletableFuture<Void> shutdown;
    private static boolean stopping;
    private static long retainedBytes;
    private static NavigationSurfaceCache.Key uploadedKey;
    private static Buffers routeBuffers, connectorBuffers;
    private static boolean textureLoaded;
    private static DynamicGpuDataStorageMapped<DrawInfo> uniforms;
    private static List<PreparedDraw> prepared = List.of();
    private static String routeStatus = "no route";

    private record Frame(long resources, NavigationSurfaceCache.Key key, RouteSurface.Mesh mesh,
                         boolean omitsGuidance, BoundaryPresentationSettings appearance, float phase,
                         Vec3 camera, Vec3 player, double visibility, List<Draw> draws) {}

    private record Draw(Vec3 origin, double distanceBase, double start, double end, double cameraDistanceSquared,
                        int firstIndex, int indexCount, Vec3 connectorDelta, RouteSurface.Orientation orientation,
                        boolean elevationCue) {}

    private record DrawInfo(Vector4f tint, float repeats, float phase, float contrast,
                            Vector3f player, float start, float end, Vec3 connectorDelta,
                            RouteSurface.Orientation orientation, float visibility) implements DynamicGpuDataStorage.DynamicGpuData {
        @Override
        public void write(ByteBuffer bytes) {
            var tangent = orientation == null ? Vec3.ZERO : orientation.tangent();
            Std140Builder.intoBuffer(bytes).putVec4(tint)
                .putVec4(repeats, phase, contrast, visibility)
                .putVec4(player.x, player.y, player.z, start)
                .putVec4(end, (float) connectorDelta.x, (float) connectorDelta.y, (float) connectorDelta.z)
                .putVec4((float) tangent.x, (float) tangent.y, (float) tangent.z, 0);
        }
    }

    private static final class Buffers {
        private final GpuBuffer vertices, indices;
        private final long bytes;
        private boolean verticesClosed, indicesClosed;

        Buffers(GpuBuffer vertices, GpuBuffer indices, long bytes) {
            this.vertices = vertices;
            this.indices = indices;
            this.bytes = bytes;
        }

        void close() {
            try {
                if (!verticesClosed) {
                    vertices.close();
                    verticesClosed = true;
                }
            } finally {
                if (!indicesClosed) {
                    indices.close();
                    indicesClosed = true;
                }
            }
        }
    }

    private record PreparedDraw(Buffers buffers, GpuBufferSlice transform, GpuBufferSlice info, int firstIndex, int indexCount) {}

    public record Diagnostics(long builds, long uploadedBytes, long stale, int completed,
                              long retainedBytes, int pendingRetirement, int drawRanges, String route, String destination) {}

    private NavigationSurfaceRenderer() {}

    public static void register() {
        NavigationSurfaceMaterial.PIPELINES.register();
        LevelExtractionEvents.END_EXTRACTION.register(context -> {
            var state = (FabricRenderState) context.levelState();
            state.setData(FRAME, extractFrame(context, CapturePurpose.of(context.levelState())));
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            NavigationPathRenderer.clear();
            cache.select(null, null);
            releaseMeshes();
        });
        ResourceManagerHelper.get(PackType.CLIENT_RESOURCES).registerReloadListener(new SimpleSynchronousResourceReloadListener() {
            @Override
            public Identifier getFabricId() { return Veiled.id("navigation_surfaces"); }

            @Override
            public void onResourceManagerReload(ResourceManager manager) {
                Minecraft.getInstance().execute(() -> {
                    NavigationGraphReceiver.reloadSettings();
                    resources++;
                    releaseMeshes();
                });
            }
        });
    }

    static java.util.concurrent.CompletableFuture<Void> shutdown() {
        if (shutdown != null) return shutdown.copy();
        stopping = true;
        resources++;
        var geometry = cache.retire();
        releaseMeshes();
        java.util.concurrent.CompletableFuture<Void> uniformsClosed = new java.util.concurrent.CompletableFuture<>();
        try {
            if (uniforms != null) {
                uniforms.close();
                uniforms = null;
            }
            uniformsClosed.complete(null);
        } catch (RuntimeException failure) { uniformsClosed.completeExceptionally(failure); }
        shutdown = java.util.concurrent.CompletableFuture.allOf(geometry, uniformsClosed,
            java.util.concurrent.CompletableFuture.allOf(retiring.values().toArray(java.util.concurrent.CompletableFuture[]::new)));
        return shutdown.copy();
    }

    static void invalidateGeometry() { cache.invalidate(); }

    public static Diagnostics diagnostics() {
        boolean destination = BoundaryRenderer.destinationPrepared();
        return new Diagnostics(cache.builds(), uploadedBytes, cache.stale(), cache.completed(),
            retainedBytes, pendingRetirement, prepared.size() + (destination ? 1 : 0), routeStatus,
            destination ? "visible" : "no visible destination");
    }

    private static Frame extractFrame(LevelExtractionContext context, CapturePurpose purpose) {
        if (stopping) return null;
        var client = Minecraft.getInstance();
        var level = context.level();
        var player = client.player;
        if (player == null || player.isSpectator() || client.level != level) {
            cache.select(null, null);
            routeStatus = "invalid view context";
            return null;
        }

        String dimension = level.dimension().identifier().toString();
        var camera = context.levelState().cameraRenderState;
        var body = player.position();
        var accepted = NavigationPathRenderer.route(level, dimension, body);
        boolean routeArrived = accepted != null && accepted.arrived();
        var desired = accepted == null || routeArrived ? null : new NavigationSurfaceCache.Key(accepted.key(), resources);
        var selection = cache.select(desired, desired == null ? null : new NavigationSurfaceCache.Input(accepted.key(),
            accepted.support(), accepted.startSegment(), accepted.base()));
        if (selection != null && !selection.key().equals(desired) && !selection.key().equals(uploadedKey)) selection = null;
        var mesh = selection == null ? null : selection.mesh();
        var key = selection == null ? desired : selection.key();
        var settings = GuidanceAppearance.SETTINGS;
        double visibility = NavigationGraphReceiver.settings().visibilityDistance();
        var draws = new ArrayList<Draw>();
        routeStatus = routeArrived ? "arrived" : key == null ? "no valid route" : "pending mesh";

        if (purpose.omitsGuidance()) {
            routeStatus = "capture";
        } else {
            if (mesh != null) {
                int segment = accepted.segment() + selection.progressOffset();
                double progress = mesh.distance(segment, accepted.fraction());
                double limit = Math.min(progress + visibility, selection.coverageEnd());
                var connector = accepted.connector();
                if (accepted.blockedSegment() >= 0) {
                    limit = Math.min(limit, Math.nextDown(mesh.distance(accepted.blockedSegment() + selection.progressOffset(), 0)));
                } else if (connector != null && connector.from().equals(body)) {
                    double joinDistance = mesh.distance(segment, connector.fraction());
                    if (joinDistance <= selection.coverageEnd()) {
                        double length = drawConnector(connector, camera, joinDistance, visibility, draws);
                        progress = joinDistance;
                        limit = Math.min(progress + visibility - length, selection.coverageEnd());
                    }
                }
                routeStatus = "progress clipped";
                boolean distanceVisible = false;
                boolean intersectsInterval = false;
                for (int i = mesh.firstSectionEndingAtOrAfter(progress); i < mesh.sections().size() && progress <= limit; i++) {
                    var section = mesh.sections().get(i);
                    if (section.start() > limit) break;
                    double from = mesh.visibleFrom(section, progress);
                    if (from > Math.min(section.end(), limit)) continue;
                    intersectsInterval = true;
                    if (distanceSquared(section.bounds(), body) > visibility * visibility) continue;
                    distanceVisible = true;
                    if (camera.cullFrustum != null && !camera.cullFrustum.isVisible(section.bounds().inflate(.001))) continue;
                    draws.add(new Draw(section.origin(), section.start(), Math.max(0, from - section.start()),
                        Math.min(section.end(), limit) - section.start(),
                        camera.pos.distanceToSqr(section.bounds().getCenter()), section.firstIndex(), section.indexCount(),
                        Vec3.ZERO, section.orientation(), false));
                }
                if (progress <= limit)
                    drawElevationCues(accepted.support().route(), mesh, segment, selection.progressOffset(), progress, limit, camera, draws);
                if (!draws.isEmpty()) routeStatus = "visible";
                else if (distanceVisible) routeStatus = "culled";
                else if (intersectsInterval) routeStatus = "distance clipped";
                else if (mesh.sections().isEmpty()) routeStatus = "empty geometry";
            }
        }

        draws.sort(Comparator.comparingDouble(Draw::cameraDistanceSquared).reversed());
        float seconds = (Util.getMillis() % 3_600_000L) / 1000f;
        return new Frame(resources, key, mesh, purpose.omitsGuidance(), settings, GuidanceAppearance.phase(settings, seconds), camera.pos, body,
            visibility, List.copyOf(draws));
    }

    private static double distanceSquared(AABB bounds, Vec3 point) {
        double x = Math.max(0, Math.max(bounds.minX - point.x, point.x - bounds.maxX));
        double y = Math.max(0, Math.max(bounds.minY - point.y, point.y - bounds.maxY));
        double z = Math.max(0, Math.max(bounds.minZ - point.z, point.z - bounds.maxZ));
        return x * x + y * y + z * z;
    }

    private static double drawConnector(NavigationPathRenderer.Connector connector, CameraRenderState camera,
            double joinDistance, double visibility, List<Draw> draws) {
        double length = 0;
        var from = connector.from();
        for (var to : connector.passage()) {
            length += from.distanceTo(to);
            from = to;
        }

        double traveled = 0;
        from = connector.from();
        for (var to : connector.passage()) {
            if (traveled >= visibility) break;
            var delta = to.subtract(from);
            var origin = from.add(0, RouteSurface.LIFT, 0);
            var bounds = new AABB(origin, origin.add(delta)).inflate(RouteSurface.HALF_WIDTH);
            double span = delta.length();
            if (span > RouteJoinBuilder.POINT_EPSILON && (camera.cullFrustum == null || camera.cullFrustum.isVisible(bounds))) {
                draws.add(new Draw(origin, joinDistance - length + traveled, 0, Math.min(1, (visibility - traveled) / span),
                    camera.pos.distanceToSqr(bounds.getCenter()), 0, CONNECTOR_INDICES.length, delta, null, false));
            }
            traveled += span;
            from = to;
        }
        return length;
    }

    private static void drawElevationCues(NavigationRoute route, RouteSurface.Mesh mesh, int segment, int offset,
            double progress, double limit, CameraRenderState camera, List<Draw> draws) {
        var types = route.segments();
        for (int i = Math.max(0, segment - offset - 1); i < types.size(); i++) {
            double start = mesh.distance(i + offset, 0);
            if (start > limit) break;
            if (types.get(i) != TraversalType.JUMP) continue;

            int end = i + 1;
            while (end < types.size() && types.get(end) == TraversalType.JUMP) end++;
            var takeoff = route.waypoints().get(i);
            var landing = route.waypoints().get(end);
            var heading = landing.subtract(takeoff).multiply(1, 0, 1).normalize().scale(TILE_LENGTH);
            if (heading.lengthSqr() > 0) {
                if (start >= progress && (i == 0 || types.get(i - 1) != TraversalType.JUMP))
                    drawElevationCue(takeoff, heading, camera, draws);
                double finish = mesh.distance(end + offset, 0);
                if (finish >= progress && finish <= limit)
                    drawElevationCue(landing, heading, camera, draws);
            }
            i = end - 1;
        }
    }

    private static void drawElevationCue(Vec3 point, Vec3 heading, CameraRenderState camera, List<Draw> draws) {
        var origin = point.subtract(heading.scale(.5)).add(0, RouteSurface.LIFT * 2, 0);
        var bounds = new AABB(origin, origin.add(heading)).inflate(RouteSurface.HALF_WIDTH);
        if (camera.cullFrustum == null || camera.cullFrustum.isVisible(bounds)) {
            draws.add(new Draw(origin, 0, 0, 1, camera.pos.distanceToSqr(point), 0, CONNECTOR_INDICES.length,
                heading, null, true));
        }
    }

    public static void prepare(LevelRenderState state) {
        var frame = ((FabricRenderState) state).getData(FRAME);
        // Each level view completes its translucent passes before the next preparation on the render thread.
        prepared = List.of();
        if (uniforms != null) uniforms.endFrame();

        var key = frame == null || frame.resources != resources ? null : frame.key;
        if (routeBuffers != null && !uploadedKey.equals(key)) retireRoute();
        if (frame == null || frame.resources != resources || frame.omitsGuidance || frame.draws.isEmpty()) return;
        if (!textureLoaded) {
            Minecraft.getInstance().getTextureManager().registerAndLoad(TEXTURE, new MipmappedTexture(TEXTURE, 4));
            textureLoaded = true;
        }
        if (uniforms == null)
            uniforms = new DynamicGpuDataStorageMapped<>("Veiled navigation uniforms", INFO_SIZE, GpuBuffer.USAGE_UNIFORM, 32);

        var next = new ArrayList<PreparedDraw>();
        var appearance = frame.appearance;
        int tint = appearance.tintRgb();
        var color = new Vector4f(ARGB.red(tint) / 255f, ARGB.green(tint) / 255f, ARGB.blue(tint) / 255f, (float) appearance.opacity());
        Matrix4f modelView = RenderSystem.getModelViewMatrixCopy();
        for (var draw : frame.draws) {
            boolean connector = draw.connectorDelta != Vec3.ZERO;
            if (connector && connectorBuffers == null) {
                connectorBuffers = upload("route connector", key, CONNECTOR_VERTICES, CONNECTOR_INDICES.length,
                    index -> CONNECTOR_INDICES[index]);
            } else if (!connector && routeBuffers == null && key != null && cache.isCurrent(key)) {
                var mesh = frame.mesh;
                routeBuffers = upload("route surface", key, mesh.vertices(), mesh.indexCount(), mesh::index);
                if (routeBuffers != null) uploadedKey = key;
            }
            var buffers = connector ? connectorBuffers : routeBuffers;
            if (buffers == null) {
                routeStatus = "upload pending";
                continue;
            }

            var offset = draw.origin.subtract(frame.camera);
            var relativePlayer = frame.player.subtract(draw.origin);
            var transform = RenderSystem.getDynamicUniforms().writeTransform(modelView, new Vector4f(1, 1, 1, 1),
                new Vector3f((float) offset.x, (float) offset.y, (float) offset.z), new Matrix4f());
            double unit = connector ? draw.connectorDelta.length() : 1;
            float phase = draw.elevationCue ? 0 : (float) ((draw.distanceBase % TILE_LENGTH) / TILE_LENGTH) - frame.phase;
            var info = new DrawInfo(color, (float) (unit / TILE_LENGTH), phase,
                (float) appearance.contrast(), new Vector3f((float) relativePlayer.x, (float) relativePlayer.y, (float) relativePlayer.z),
                (float) draw.start, (float) draw.end, draw.connectorDelta, draw.orientation, (float) frame.visibility);
            next.add(new PreparedDraw(buffers, transform, uniforms.writeData(info), draw.firstIndex, draw.indexCount));
        }
        prepared = List.copyOf(next);
    }

    private static Buffers upload(String label, Object key, List<RouteSurface.Vertex> vertices, int indexCount, IntUnaryOperator indexAt) {
        int vertexBytes = vertices.size() * DefaultVertexFormat.POSITION_TEX.getVertexSize();
        int indexBytes = indexCount * Integer.BYTES;
        int total = vertexBytes + indexBytes;
        if (retainedBytes + total > GPU_BUDGET) return null;
        var vertexData = MemoryUtil.memAlloc(vertexBytes);
        try {
            for (var vertex : vertices) {
                var pos = vertex.position();
                vertexData.putFloat((float) pos.x).putFloat((float) pos.y).putFloat((float) pos.z)
                    .putFloat((float) vertex.distance()).putFloat(vertex.across());
            }
            var indexData = MemoryUtil.memAlloc(indexBytes);
            try {
                for (int i = 0; i < indexCount; i++) indexData.putInt(indexAt.applyAsInt(i));
                var device = RenderSystem.getDevice();
                var vertexBuffer = device.createBuffer(() -> "Veiled " + label + " vertices", GpuBuffer.USAGE_VERTEX, vertexData.flip());
                try {
                    var indexBuffer = device.createBuffer(() -> "Veiled " + label + " indices", GpuBuffer.USAGE_INDEX, indexData.flip());
                    retainedBytes += total;
                    uploadedBytes += total;
                    Veiled.LOGGER.debug("Navigation surface uploaded type={} key={} bytes={} total={} retained={}",
                        label, key, total, uploadedBytes, retainedBytes);
                    return new Buffers(vertexBuffer, indexBuffer, total);
                } catch (RuntimeException | Error failure) {
                    RenderSystem.queueFencedTask(vertexBuffer::close);
                    throw failure;
                }
            } finally {
                MemoryUtil.memFree(indexData);
            }
        } finally {
            MemoryUtil.memFree(vertexData);
        }
    }

    public static void render(RenderPass pass) { draw(pass, NavigationSurfaceMaterial.PIPELINES.classic(), null); }

    public static void renderTemporal(RenderPass pass, GpuBuffer temporal, boolean mask) {
        var pipeline = mask ? NavigationSurfaceMaterial.PIPELINES.reactiveMask() : NavigationSurfaceMaterial.PIPELINES.temporal();
        draw(pass, pipeline, temporal);
    }

    public static void renderOit(OitStage stage, RenderPass pass) {
        draw(pass, NavigationSurfaceMaterial.PIPELINES.oit().getPipeline(stage), null);
    }

    private static void draw(RenderPass pass, RenderPipeline pipeline, GpuBuffer temporal) {
        if (prepared.isEmpty()) return;
        pass.pushDebugGroup(() -> "Veiled navigation surfaces");
        try {
            var texture = Minecraft.getInstance().getTextureManager().getTexture(TEXTURE);
            RenderSystem.bindDefaultUniforms(pass);
            pass.setPipeline(RenderSystem.getCompiledPipeline(pipeline));
            pass.setUniform("Sampler0", texture.getTextureView(), texture.getSampler());
            if (temporal != null) pass.setUniform("TemporalFrameInfo", temporal);
            boolean submittedRoute = false;
            for (var draw : prepared) {
                pass.setUniform("DynamicTransforms", draw.transform);
                pass.setUniform("NavigationInfo", draw.info);
                pass.setVertexBuffer(0, draw.buffers.vertices.slice());
                pass.setIndexBuffer(draw.buffers.indices, IndexType.INT);
                pass.drawIndexed(draw.indexCount, 1, draw.firstIndex, 0, 0);
                submittedRoute |= draw.buffers == routeBuffers;
            }
            if (pipeline != NavigationSurfaceMaterial.PIPELINES.reactiveMask() && submittedRoute && uploadedKey != null) NavigationPathRenderer.routeDrawn(uploadedKey.geometry());
        } finally {
            pass.popDebugGroup();
        }
    }

    private static void releaseMeshes() {
        prepared = List.of();
        retireRoute();
        if (connectorBuffers != null) {
            retire(connectorBuffers);
            connectorBuffers = null;
        }
    }

    private static void retireRoute() {
        if (routeBuffers == null) return;
        retire(routeBuffers);
        routeBuffers = null;
        uploadedKey = null;
    }

    private static void retire(Buffers buffers) {
        var receipt = new java.util.concurrent.CompletableFuture<Void>();
        if (retiring.putIfAbsent(buffers, receipt) != null) return;
        pendingRetirement++;
        try {
            RenderSystem.queueFencedTask(() -> {
                try {
                    buffers.close();
                    pendingRetirement--;
                    retainedBytes -= buffers.bytes;
                    retiring.remove(buffers);
                    receipt.complete(null);
                } catch (RuntimeException | Error failure) { receipt.completeExceptionally(failure); }
            });
        } catch (RuntimeException | Error failure) { receipt.completeExceptionally(failure); }
    }
}
