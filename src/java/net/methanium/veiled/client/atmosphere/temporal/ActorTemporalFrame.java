package net.methanium.veiled.client.atmosphere.temporal;

import static net.methanium.veiled.client.atmosphere.RendererContract.TEMPORAL_ACTOR_CAPACITY;
import static net.methanium.veiled.client.atmosphere.RendererContract.TEMPORAL_ACTOR_FIRST_OWNER;
import static net.methanium.veiled.client.atmosphere.RendererContract.TEMPORAL_ACTOR_LAST_OWNER;
import static net.methanium.veiled.client.atmosphere.RendererContract.TEMPORAL_ACTOR_VERTEX_TAG;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.backend.opengl.GlTexture;
import java.lang.ref.WeakReference;
import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.client.rendering.v1.RenderStateDataKey;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.client.atmosphere.ClientShaderHistory;
import net.methanium.veiled.mixin.client.atmosphere.SceneModelPartAccess;
import net.minecraft.client.model.Model;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.texture.UvMapping;
import net.minecraft.world.entity.Entity;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector2f;
import org.lwjgl.system.MemoryUtil;

public final class ActorTemporalFrame {
    private static final int COLUMNS = 5;
    private static final int ROW_FLOATS = COLUMNS * 4;
    private static final RenderStateDataKey<Identity> IDENTITY = RenderStateDataKey.create(() -> "veiled actor motion");
    private static ActorTemporalFrame preparing;

    private final Map<Part, Sample> previous = new HashMap<>();
    private final Map<Part, Sample> current = new HashMap<>();
    private final Set<Integer> previousOwners = new HashSet<>();
    private final float[] rows = new float[TEMPORAL_ACTOR_CAPACITY * ROW_FLOATS];
    private final Matrix4f previousProjection = new Matrix4f();
    private ModelFeatureRenderer.Submit<?> submit;
    private Identity actor;
    private Vector2f previousEpoch;
    private GlTexture texture;
    private int previousFrame = -1;
    private int nextOwner = TEMPORAL_ACTOR_FIRST_OWNER;
    private int count;
    private boolean ready;
    private boolean failed;

    public static void identify(EntityRenderState state, Entity entity) {
        state.setData(IDENTITY, new Identity(entity.getUUID(), new WeakReference<>(entity)));
    }

    public void begin(int frame, Matrix4fc projection) {
        preparing = this;
        ready = false;
        count = 0;
        var epoch = ClientShaderHistory.uniform();
        if (frame != previousFrame + 1 || !epoch.equals(previousEpoch)
                || ClientTemporalFrame.current().cameraDelta().w != 1.0f
                || !previousProjection.equals(projection, 1e-5f)) {
            previous.clear();
            previousOwners.clear();
        }

        previousFrame = frame;
        previousEpoch = epoch;
        previousProjection.set(projection);
    }

    public static void beginModel(ModelFeatureRenderer.Submit<?> model) {
        var frame = preparing;
        if (frame == null || frame.failed || model.renderType().hasBlending()
                || model.sheetedDecalPose() != null
                || !(model.state() instanceof EntityRenderState state)) return;

        var identity = state.getData(IDENTITY);
        if (identity != null && !state.isInvisible && identity.entity().get() != null) {
            frame.submit = model;
            frame.actor = identity;
        }
    }

    public static void endModel() {
        var frame = preparing;
        if (frame != null) {
            frame.submit = null;
            frame.actor = null;
        }
    }

    public static int tag(ModelPart part, Matrix4fc pose) {
        var frame = preparing;
        if (frame == null || frame.submit == null || part.isEmpty()
                || !pose.isFinite() || Math.abs(pose.determinant()) < 1e-8f) return 0;

        for (var cube : ((SceneModelPartAccess) (Object) part).veiled$cubes()) {
            if (cube.getClass() != ModelPart.Cube.class) return 0;
        }
        return frame.record(part, pose);
    }

    private int record(ModelPart part, Matrix4fc pose) {
        var key = new Part(actor.uuid(), submit.model(), part, submit.renderType(), submit.uvMapping(),
            submit.tintedColor(), submit.overlayCoords());
        var duplicate = current.get(key);
        if (duplicate != null) {
            rows[duplicate.row() * ROW_FLOATS + 16] = 0.0f;
            return 0;
        }
        if (count == TEMPORAL_ACTOR_CAPACITY) return 0;

        var prior = previous.get(key);
        if (prior != null && prior.actor().get() != actor.entity().get()) prior = null;
        int owner = prior == null ? allocateOwner() : prior.owner();
        int row = count++;
        int offset = row * ROW_FLOATS;
        if (prior != null) new Matrix4f(pose).invert().mulLocal(prior.pose()).get(rows, offset);
        rows[offset + 16] = owner;
        rows[offset + 17] = prior == null ? 0.0f : 1.0f;
        current.put(key, new Sample(owner, row, actor.entity(), new Matrix4f(pose)));
        // Iris preserves this channel in both its immediate builder and Sodium's model serializer.
        return TEMPORAL_ACTOR_VERTEX_TAG + row;
    }

    private int allocateOwner() {
        int owner;
        do {
            owner = nextOwner;
            nextOwner = nextOwner == TEMPORAL_ACTOR_LAST_OWNER ? TEMPORAL_ACTOR_FIRST_OWNER : nextOwner + 1;
        } while (previousOwners.contains(owner));
        return owner;
    }

    public void finish(boolean rendered) {
        preparing = null;
        previous.clear();
        previousOwners.clear();
        if (rendered && count != 0 && !failed) {
            current.forEach((key, sample) -> {
                if (rows[sample.row() * ROW_FLOATS + 16] != 0.0f) {
                    previous.put(key, sample);
                    previousOwners.add(sample.owner());
                }
            });
            upload();
        }
        current.clear();
    }

    private void upload() {
        ByteBuffer data = null;
        try {
            var device = RenderSystem.getDevice();
            if (texture == null) {
                texture = (GlTexture) device.createTexture(() -> "Veiled actor motion",
                    GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_TEXTURE_BINDING, GpuFormat.RGBA32_FLOAT,
                    COLUMNS, TEMPORAL_ACTOR_CAPACITY, 1, 1);
            }

            data = MemoryUtil.memAlloc(count * ROW_FLOATS * Float.BYTES);
            data.asFloatBuffer().put(rows, 0, count * ROW_FLOATS);
            device.createCommandEncoder().writeToTexture(texture, data, 0, 0, 0, 0, COLUMNS, count);
            ready = true;
        } catch (RuntimeException | OutOfMemoryError failure) {
            failed = true;
            Veiled.LOGGER.warn("Could not publish Veiled actor motion", failure);
        } finally {
            MemoryUtil.memFree(data);
        }
    }

    public int textureId() {
        return ready ? texture.glId() : 0;
    }

    public void close() {
        if (texture != null) RenderSystem.queueFencedTask(texture::close);
        texture = null;
        ready = false;
    }

    private record Identity(UUID uuid, WeakReference<Entity> entity) {}
    private record Part(UUID uuid, Model<?> model, ModelPart part, RenderType renderType, UvMapping uvMapping,
                        int color, int overlay) {}
    private record Sample(int owner, int row, WeakReference<Entity> actor, Matrix4f pose) {}
}
