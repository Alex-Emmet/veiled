package net.methanium.veiled.client.atmosphere;

import com.mojang.logging.LogUtils;
import java.util.Set;
import jdk.jfr.Category;
import jdk.jfr.DataAmount;
import jdk.jfr.Event;
import jdk.jfr.Label;
import jdk.jfr.Name;
import net.irisshaders.iris.gl.image.GlImage;
import net.irisshaders.iris.shaderpack.properties.PackDirectives;
import net.irisshaders.iris.targets.RenderTargets;
import org.lwjgl.opengl.GL45C;

public final class RendererAllocationLedger {
    private RendererAllocationLedger() {}

    public static void capture(long pipeline, RenderTargets targets, PackDirectives directives, Set<GlImage> images) {
        long bytes = 0;
        var targetSettings = directives.getRenderTargetDirectives().getRenderTargetSettings();
        for (int index = 0; index < targets.getRenderTargetCount(); index++) {
            var target = targets.get(index);
            if (target == null) continue;

            var settings = targetSettings.get(index);
            boolean retained = settings != null && !settings.shouldClear();
            bytes += record(pipeline, "colortex" + index, target.getInternalFormat().name(), target.getMainTexture(), 2, retained);
        }
        for (var image : images) {
            if (image.getName().startsWith("veiled")) {
                bytes += record(pipeline, image.getName(), image.getInternalFormat().name(), image.getId(), 1, !image.shouldClear());
            }
        }
        LogUtils.getLogger().info("Veiled pipeline {} at {}x{} uses {} nominal base-level color and image bytes; limits: {} attachments, {} draw buffers, {} image units",
            pipeline, targets.getCurrentWidth(), targets.getCurrentHeight(), bytes,
            GL45C.glGetInteger(GL45C.GL_MAX_COLOR_ATTACHMENTS), GL45C.glGetInteger(GL45C.GL_MAX_DRAW_BUFFERS),
            GL45C.glGetInteger(GL45C.GL_MAX_IMAGE_UNITS));
    }

    private static long record(long pipeline, String resource, String format, int texture, int copies, boolean retained) {
        int width = textureLevel(texture, GL45C.GL_TEXTURE_WIDTH);
        int height = Math.max(1, textureLevel(texture, GL45C.GL_TEXTURE_HEIGHT));
        int layers = Math.max(1, textureLevel(texture, GL45C.GL_TEXTURE_DEPTH));
        int bits = textureLevel(texture, GL45C.GL_TEXTURE_RED_SIZE) + textureLevel(texture, GL45C.GL_TEXTURE_GREEN_SIZE)
            + textureLevel(texture, GL45C.GL_TEXTURE_BLUE_SIZE) + textureLevel(texture, GL45C.GL_TEXTURE_ALPHA_SIZE);
        long bytes = ((long) width * height * layers * copies * bits + 7) / 8;

        var event = new AllocationEvent();
        event.pipeline = pipeline;
        event.resource = resource;
        event.format = format;
        event.width = width;
        event.height = height;
        event.layers = layers;
        event.copies = copies;
        event.retained = retained;
        event.nominalBytes = bytes;
        event.commit();
        return bytes;
    }

    private static int textureLevel(int texture, int attribute) {
        return GL45C.glGetTextureLevelParameteri(texture, 0, attribute);
    }

    @Name("veiled.RendererAllocation")
    @Label("Renderer color and image allocation")
    @Category({"Veiled", "Rendering"})
    private static final class AllocationEvent extends Event {
        long pipeline;
        String resource;
        String format;
        int width;
        int height;
        int layers;
        int copies;
        boolean retained;
        @DataAmount long nominalBytes;
    }
}
