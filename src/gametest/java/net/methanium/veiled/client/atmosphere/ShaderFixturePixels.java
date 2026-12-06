package net.methanium.veiled.client.atmosphere;

import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.gl.texture.InternalTextureFormat;
import net.irisshaders.iris.pipeline.IrisRenderingPipeline;
import net.irisshaders.iris.targets.RenderTarget;
import org.lwjgl.opengl.GL45C;

@SuppressWarnings("UnstableApiUsage")
final class ShaderFixturePixels {
    static final Attachment GEOMETRY = new Attachment(0, InternalTextureFormat.RGBA16F, Stage.PREPARE);
    static final Attachment PRE_DISPLAY_SCENE = new Attachment(0, InternalTextureFormat.RGBA16F, Stage.PRE_DISPLAY);
    private static final int[] PACK_LAYOUT = {
        GL45C.GL_PACK_ALIGNMENT, GL45C.GL_PACK_ROW_LENGTH, GL45C.GL_PACK_IMAGE_HEIGHT,
        GL45C.GL_PACK_SKIP_PIXELS, GL45C.GL_PACK_SKIP_ROWS, GL45C.GL_PACK_SKIP_IMAGES, GL45C.GL_PACK_SWAP_BYTES
    };

    record Attachment(int number, InternalTextureFormat format, Stage stage, boolean fullResolution) {
        Attachment(int number, InternalTextureFormat format, Stage stage) {
            this(number, format, stage, true);
        }
    }
    record Pixel(float red, float green, float blue, float alpha) {}
    enum Stage { PREPARE, DEFERRED, OTHER_DEFERRED_SIDE, PRE_DISPLAY }

    private ShaderFixturePixels() {}

    static List<List<Pixel>> capture(ClientGameTestContext test, int radius, List<Attachment> attachments) {
        var request = test.computeOnClient(client -> request(radius, attachments));
        try {
            test.waitFor(client -> switch (GL45C.glClientWaitSync(request.fence(), GL45C.GL_SYNC_FLUSH_COMMANDS_BIT, 0)) {
                case GL45C.GL_ALREADY_SIGNALED, GL45C.GL_CONDITION_SATISFIED -> true;
                case GL45C.GL_TIMEOUT_EXPIRED -> false;
                default -> throw new AssertionError("GPU fixture readback fence failed");
            }, 600);
            return test.computeOnClient(client -> request.read());
        } finally {
            test.runOnClient(client -> {
                GL45C.glDeleteSync(request.fence());
                GL45C.glDeleteBuffers(request.buffer());
            });
        }
    }

    static void requireTargets(ClientGameTestContext test, List<Attachment> attachments) {
        test.runOnClient(client -> {
            var targets = ShaderFixtureCapture.renderTargets(pipeline());
            var scene = targets.get(0);
            for (var attachment : attachments) {
                requireAttachment(attachment, targets.get(attachment.number()), scene);
            }
        });
    }

    private static IrisRenderingPipeline pipeline() {
        if (Iris.getPipelineManager().getPipelineNullable() instanceof IrisRenderingPipeline pipeline) return pipeline;
        throw new AssertionError("Iris is missing the fixture render targets");
    }

    private static void requireAttachment(Attachment attachment, RenderTarget target, RenderTarget scene) {
        if (target == null || target.getInternalFormat() != attachment.format() || (attachment.fullResolution()
                && (target.getWidth() != scene.getWidth() || target.getHeight() != scene.getHeight()))) {
            throw new AssertionError("Iris did not allocate the expected target " + attachment);
        }
    }

    private static PatchReadback request(int radius, List<Attachment> attachments) {
        var pipeline = pipeline();
        var targets = ShaderFixtureCapture.renderTargets(pipeline);
        var scene = targets.get(0);
        int side = 2 * radius + 1;
        int bytesPerTarget = side * side * 4 * Float.BYTES;
        int size = bytesPerTarget * attachments.size();
        int buffer = GL45C.glCreateBuffers();
        try {
            GL45C.glNamedBufferStorage(buffer, size, GL45C.GL_MAP_READ_BIT);
            return readPacked(buffer, () -> {
                for (int index = 0; index < attachments.size(); index++) {
                    var attachment = attachments.get(index);
                    var target = targets.get(attachment.number());
                    requireAttachment(attachment, target, scene);
                    if (side > target.getWidth() || side > target.getHeight()) {
                        throw new AssertionError("Readback region exceeds target " + attachment);
                    }
                    boolean alternate = switch (attachment.stage()) {
                        case PREPARE -> pipeline.getFlippedAfterPrepare().contains(attachment.number());
                        case DEFERRED -> pipeline.getFlippedAfterTranslucent().contains(attachment.number());
                        case OTHER_DEFERRED_SIDE -> !pipeline.getFlippedAfterTranslucent().contains(attachment.number());
                        case PRE_DISPLAY -> readsFromAlternateBeforeDisplay(pipeline, attachment.number());
                    };
                    int texture = alternate ? target.getAltTexture() : target.getMainTexture();
                    GL45C.glGetTextureSubImage(texture, 0, target.getWidth() / 2 - radius, target.getHeight() / 2 - radius, 0,
                        side, side, 1, GL45C.GL_RGBA, GL45C.GL_FLOAT, bytesPerTarget, (long) index * bytesPerTarget);
                }
                long fence = GL45C.glFenceSync(GL45C.GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
                if (fence == 0) throw new AssertionError("Cannot create the GPU fixture readback fence");
                return new PatchReadback(buffer, fence, size, side * side);
            });
        } catch (RuntimeException | Error failure) {
            GL45C.glDeleteBuffers(buffer);
            throw failure;
        }
    }

    static <T> T readPacked(int buffer, Supplier<T> read) {
        int previousBuffer = GL45C.glGetInteger(GL45C.GL_PIXEL_PACK_BUFFER_BINDING);
        int[] previousLayout = new int[PACK_LAYOUT.length];
        for (int index = 0; index < PACK_LAYOUT.length; index++) previousLayout[index] = GL45C.glGetInteger(PACK_LAYOUT[index]);
        try {
            GL45C.glBindBuffer(GL45C.GL_PIXEL_PACK_BUFFER, buffer);
            for (int layout : PACK_LAYOUT) GL45C.glPixelStorei(layout, layout == GL45C.GL_PACK_ALIGNMENT ? Integer.BYTES : 0);
            return read.get();
        } finally {
            GL45C.glBindBuffer(GL45C.GL_PIXEL_PACK_BUFFER, previousBuffer);
            for (int index = 0; index < PACK_LAYOUT.length; index++) GL45C.glPixelStorei(PACK_LAYOUT[index], previousLayout[index]);
        }
    }

    private static boolean readsFromAlternateBeforeDisplay(IrisRenderingPipeline pipeline, int target) {
        try {
            var rendererField = IrisRenderingPipeline.class.getDeclaredField("finalPassRenderer");
            rendererField.setAccessible(true);
            var renderer = rendererField.get(pipeline);
            var passField = renderer.getClass().getDeclaredField("finalPass");
            passField.setAccessible(true);
            var pass = passField.get(renderer);
            if (pass == null) throw new AssertionError("Iris is missing the final display pass");

            var flips = pass.getClass().getDeclaredField("stageReadsFromAlt");
            flips.setAccessible(true);
            return ((java.util.Set<?>) flips.get(pass)).contains(target);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError("Cannot identify the linear input to the Iris final display pass", failure);
        }
    }

    private record PatchReadback(int buffer, long fence, int size, int pixelsPerTarget) {
        List<List<Pixel>> read() {
            var mapped = GL45C.glMapNamedBufferRange(buffer, 0, size, GL45C.GL_MAP_READ_BIT);
            if (mapped == null) throw new AssertionError("Cannot map the GPU fixture readback");
            try {
                var values = mapped.order(ByteOrder.nativeOrder()).asFloatBuffer();
                var attachments = new ArrayList<List<Pixel>>();
                while (values.hasRemaining()) {
                    var pixels = new ArrayList<Pixel>(pixelsPerTarget);
                    for (int pixel = 0; pixel < pixelsPerTarget; pixel++) {
                        pixels.add(new Pixel(values.get(), values.get(), values.get(), values.get()));
                    }
                    attachments.add(pixels);
                }
                return attachments;
            } finally {
                if (!GL45C.glUnmapNamedBuffer(buffer)) throw new AssertionError("GPU fixture readback contents became invalid");
            }
        }
    }
}
