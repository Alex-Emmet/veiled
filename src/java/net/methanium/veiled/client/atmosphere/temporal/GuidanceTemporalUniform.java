package net.methanium.veiled.client.atmosphere.temporal;

import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.UniformType;
import net.minecraft.client.renderer.MappableRingBuffer;

public final class GuidanceTemporalUniform {
    public static final BindGroupLayout LAYOUT = BindGroupLayout.builder()
        .withUniform("TemporalFrameInfo", UniformType.UNIFORM_BUFFER).build();
    private static MappableRingBuffer buffers;

    private GuidanceTemporalUniform() {}

    public static void prepare(ClientTemporalFrame.Frame frame) {
        if (buffers == null) {
            buffers = new MappableRingBuffer(() -> "Veiled guidance temporal frame",
                GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_MAP_WRITE, 4 * Float.BYTES);
        }

        buffers.rotate();
        GpuBuffer buffer = buffers.currentBuffer();
        float x = frame.jitter().x;
        float y = frame.jitter().y;
        try (var view = buffer.map(false, true)) {
            Std140Builder.intoBuffer(view.data()).putVec4(x, y, x * frame.width(), y * frame.height());
        }
    }

    public static GpuBuffer current() { return buffers.currentBuffer(); }

    public static void close() {
        if (buffers != null) {
            buffers.close();
            buffers = null;
        }
    }
}
