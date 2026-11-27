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
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.FabricRenderState;
import net.fabricmc.fabric.api.client.rendering.v1.RenderStateDataKey;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionEvents;
import net.fabricmc.fabric.api.resource.ResourceManagerHelper;
import net.fabricmc.fabric.api.resource.SimpleSynchronousResourceReloadListener;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.client.photography.CapturePurpose;
import net.methanium.veiled.client.presentation.GuidanceAppearance;
import net.methanium.veiled.config.model.BoundaryPresentationSettings;
import net.methanium.veiled.config.persistence.ConfigStore;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.DynamicGpuDataStorage;
import net.minecraft.client.renderer.DynamicGpuDataStorageMapped;
import net.minecraft.client.renderer.oit.OitStage;
import net.minecraft.client.renderer.state.level.LevelRenderState;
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
    private static final int INFO_SIZE = new Std140SizeCalculator().putVec4().putVec4().putVec4().putVec4().get();
    private static final long GPU_BUDGET = 8 * 1024 * 1024;
    private static final NavigationSurfaceCache cache = new NavigationSurfaceCache();
    private static final double visibility = ConfigStore.loadNavigationSettings().visibilityDistance();
    private static long resources;
    private static long uploadedBytes;
    private static int pendingRetirement;
    private static final java.util.Map<Buffers, java.util.concurrent.CompletableFuture<Void>> retiring = new java.util.concurrent.ConcurrentHashMap<>();
    private static java.util.concurrent.CompletableFuture<Void> shutdown;
    private static boolean stopping;
    private static long retainedBytes;
    private static NavigationSurfaceCache.Key uploadedKey;
    private static Buffers routeBuffers;
    private static Buffers ringBuffers;
    private static DynamicGpuDataStorageMapped<DrawInfo> uniforms;
    private static List<PreparedDraw> prepared = List.of();
    private static String routeStatus = "no route";
    private static String ringStatus = "no target";

    private record Frame(long resources, NavigationSurfaceCache.Key key, RouteSurface.Mesh mesh,
                         boolean omitsGuidance, BoundaryPresentationSettings appearance, float phase,
                         Vec3 camera, Vec3 player, List<Draw> draws) {}

    private record Draw(Vec3 origin, double distanceBase, double start, double end, double cameraDistanceSquared,
                        float ringRadius, float bandWidth, int firstIndex, int indexCount) {}

    private record DrawInfo(Vector4f tint, float repeats, float phase, float contrast,
                            Vector3f player, float start, float end, float radius, float width) implements DynamicGpuDataStorage.DynamicGpuData {
        @Override
        public void write(ByteBuffer bytes) {
            Std140Builder.intoBuffer(bytes).putVec4(tint)
                .putVec4(repeats, phase, contrast, (float) visibility)
                .putVec4(player.x, player.y, player.z, start)
                .putVec4(radius, width, (float) (2 * Math.PI * radius), end);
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
        NavigationSurfaceMaterial.register();
        LevelExtractionEvents.END_EXTRACTION.register(context -> {
            var state = (FabricRenderState) context.levelState();
            state.setData(FRAME, extractFrame(context, CapturePurpose.of(context.levelState())));
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            NavigationPathRenderer.clear();
            NavigationPathRenderer.clearTarget();
            cache.select(null, null);
            releaseMeshes();
        });
        ResourceManagerHelper.get(PackType.CLIENT_RESOURCES).registerReloadListener(new SimpleSynchronousResourceReloadListener() {
            @Override
            public Identifier getFabricId() { return Veiled.id("navigation_surfaces"); }

            @Override
            public void onResourceManagerReload(ResourceManager manager) {
                Minecraft.getInstance().execute(() -> {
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
        return new Diagnostics(cache.builds(), uploadedBytes, cache.stale(), cache.completed(),
            retainedBytes, pendingRetirement, prepared.size(), routeStatus, ringStatus);
    }

    private static Frame extractFrame(LevelExtractionContext context, CapturePurpose purpose) {
        if (stopping) return null;
        var client = Minecraft.getInstance();
        var level = context.level();
        var player = client.player;
        if (player == null || player.isSpectator() || client.level != level) {
            cache.select(null, null);
            routeStatus = ringStatus = "invalid view context";
            return null;
        }

        String dimension = level.dimension().identifier().toString();
        var camera = context.levelState().cameraRenderState;
        var body = player.position();
        var accepted = NavigationPathRenderer.route(level, dimension, body);
        var target = NavigationPathRenderer.destination(level, dimension);
        boolean arrived = target != null && target.contains(body.x, body.y, body.z);
        boolean routeArrived = accepted != null && accepted.arrived();
        var desired = accepted == null || routeArrived ? null : new NavigationSurfaceCache.Key(accepted.key(), resources);
        var selection = cache.select(desired, desired == null ? null : new NavigationSurfaceCache.Input(accepted.key(),
            accepted.support(), accepted.startSegment(), accepted.base()));
        if (selection != null && !selection.key().equals(desired) && !selection.key().equals(uploadedKey)) selection = null;
        var mesh = selection == null ? null : selection.mesh();
        var key = selection == null ? desired : selection.key();
        var settings = GuidanceAppearance.SETTINGS;
        var draws = new ArrayList<Draw>();
        routeStatus = routeArrived ? "arrived" : key == null ? "no valid route" : "pending mesh";
        ringStatus = target == null ? "no target" : arrived ? "arrived" : "distance clipped";

        if (purpose.omitsGuidance()) {
            routeStatus = ringStatus = "capture";
        } else {
            if (mesh != null) {
                double progress = mesh.distance(accepted.segment() + selection.progressOffset(), accepted.fraction());
                double limit = Math.min(progress + visibility, selection.coverageEnd());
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
                        camera.pos.distanceToSqr(section.bounds().getCenter()), 0, 0, section.firstIndex(), section.indexCount()));
                }
                if (!draws.isEmpty()) routeStatus = "visible";
                else if (distanceVisible) routeStatus = "culled";
                else if (intersectsInterval) routeStatus = "distance clipped";
                else if (mesh.sections().isEmpty()) routeStatus = "empty geometry";
            }
            if (target != null && !arrived) {
                var anchor = target.anchor();
                var center = new Vec3(anchor.x(), anchor.y() + RouteSurface.LIFT, anchor.z());
                double radius = target.horizontalRadius();
                double width = Math.min(DestinationRing.BAND_WIDTH, radius * DestinationRing.MAX_RELATIVE_WIDTH);
                var radial = center.subtract(body);
                double horizontal = Math.hypot(radial.x, radial.z);
                if ((float) width <= 0 || !Float.isFinite((float) (2 * Math.PI * radius))) {
                    ringStatus = "unsupported radius";
                } else if (horizontal + visibility >= radius - width && horizontal - visibility <= radius) {
                    var bounds = new AABB(center, center).inflate(radius, .001, radius);
                    if (camera.cullFrustum == null || camera.cullFrustum.isVisible(bounds)) {
                        draws.add(new Draw(center, 0, 0, 0, camera.pos.distanceToSqr(center),
                            (float) radius, (float) width, 0, DestinationRing.SIDES * 6));
                        ringStatus = "visible";
                    } else {
                        ringStatus = "culled";
                    }
                }
            }
        }

        draws.sort(Comparator.comparingDouble(Draw::cameraDistanceSquared).reversed());
        float seconds = (Util.getMillis() % 3_600_000L) / 1000f;
        return new Frame(resources, key, mesh, purpose.omitsGuidance(), settings, GuidanceAppearance.phase(settings, seconds), camera.pos, body,
            List.copyOf(draws));
    }

    private static double distanceSquared(AABB bounds, Vec3 point) {
        double x = Math.max(0, Math.max(bounds.minX - point.x, point.x - bounds.maxX));
        double y = Math.max(0, Math.max(bounds.minY - point.y, point.y - bounds.maxY));
        double z = Math.max(0, Math.max(bounds.minZ - point.z, point.z - bounds.maxZ));
        return x * x + y * y + z * z;
    }

    public static void prepare(LevelRenderState state) {
        var frame = ((FabricRenderState) state).getData(FRAME);
        // Each level view completes its translucent passes before the next preparation on the render thread.
        prepared = List.of();
        if (uniforms != null) uniforms.endFrame();

        var key = frame == null || frame.resources != resources ? null : frame.key;
        if (routeBuffers != null && !uploadedKey.equals(key)) retireRoute();
        if (frame == null || frame.resources != resources || frame.omitsGuidance || frame.draws.isEmpty()) return;
        GuidanceAppearance.prepareTexture();
        if (uniforms == null)
            uniforms = new DynamicGpuDataStorageMapped<>("Veiled navigation uniforms", INFO_SIZE, GpuBuffer.USAGE_UNIFORM, 32);

        var next = new ArrayList<PreparedDraw>();
        var appearance = frame.appearance;
        int tint = appearance.tintRgb();
        var color = new Vector4f(ARGB.red(tint) / 255f, ARGB.green(tint) / 255f, ARGB.blue(tint) / 255f, (float) appearance.opacity());
        double scale = appearance.textureScale();
        Matrix4f modelView = RenderSystem.getModelViewMatrixCopy();
        for (var draw : frame.draws) {
            final Buffers buffers;
            if (draw.ringRadius > 0) {
                if (ringBuffers == null)
                    ringBuffers = upload("destination ring", resources, DestinationRing.VERTICES, DestinationRing.SIDES * 6,
                        DestinationRing::index);
                buffers = ringBuffers;
            } else {
                if (routeBuffers == null && key != null && cache.isCurrent(key)) {
                    var mesh = frame.mesh;
                    routeBuffers = upload("route surface", key, mesh.vertices(), mesh.indexCount(), mesh::index);
                    if (routeBuffers != null) uploadedKey = key;
                }
                buffers = routeBuffers;
            }
            if (buffers == null) {
                if (draw.ringRadius > 0) ringStatus = "upload pending";
                else routeStatus = "upload pending";
                continue;
            }

            var offset = draw.origin.subtract(frame.camera);
            var relativePlayer = frame.player.subtract(draw.origin);
            var transform = RenderSystem.getDynamicUniforms().writeTransform(modelView, new Vector4f(1, 1, 1, 1),
                new Vector3f((float) offset.x, (float) offset.y, (float) offset.z), new Matrix4f());
            var info = new DrawInfo(color, (float) (1 / scale), frame.phase + (float) ((draw.distanceBase % scale) / scale),
                (float) appearance.contrast(), new Vector3f((float) relativePlayer.x, (float) relativePlayer.y, (float) relativePlayer.z),
                (float) draw.start, (float) draw.end, draw.ringRadius, draw.bandWidth);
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

    public static void render(RenderPass pass) { draw(pass, NavigationSurfaceMaterial.CLASSIC); }

    public static void renderOit(OitStage stage, RenderPass pass) { draw(pass, NavigationSurfaceMaterial.OIT.getPipeline(stage)); }

    private static void draw(RenderPass pass, RenderPipeline pipeline) {
        if (prepared.isEmpty()) return;
        pass.pushDebugGroup(() -> "Veiled navigation surfaces");
        try {
            var texture = Minecraft.getInstance().getTextureManager().getTexture(GuidanceAppearance.TEXTURE);
            RenderSystem.bindDefaultUniforms(pass);
            pass.setPipeline(RenderSystem.getCompiledPipeline(pipeline));
            pass.setUniform("Sampler0", texture.getTextureView(), texture.getSampler());
            for (var draw : prepared) {
                pass.setUniform("DynamicTransforms", draw.transform);
                pass.setUniform("NavigationInfo", draw.info);
                pass.setVertexBuffer(0, draw.buffers.vertices.slice());
                pass.setIndexBuffer(draw.buffers.indices, IndexType.INT);
                pass.drawIndexed(draw.indexCount, 1, draw.firstIndex, 0, 0);
            }
        } finally {
            pass.popDebugGroup();
        }
    }

    private static void releaseMeshes() {
        prepared = List.of();
        retireRoute();
        if (ringBuffers != null) {
            retire(ringBuffers);
            ringBuffers = null;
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
