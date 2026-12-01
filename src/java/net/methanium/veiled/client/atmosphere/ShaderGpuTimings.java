package net.methanium.veiled.client.atmosphere;

import com.mojang.logging.LogUtils;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL33C;

public final class ShaderGpuTimings implements AutoCloseable {
    private static final int CAPACITY = 24;
    private static final int SAMPLE_INTERVAL = 30;

    private final int[] queries = new int[CAPACITY * 2];
    private final String[] stages = new String[CAPACITY];
    private final long[] frames = new long[CAPACITY];
    private long frame;
    private int head, pending, skipped;

    public static ShaderGpuTimings create() {
        if (!Boolean.getBoolean("veiled.shader.timings") || !GL.getCapabilities().OpenGL33
                || GL15C.glGetQueryi(GL33C.GL_TIMESTAMP, GL15C.GL_QUERY_COUNTER_BITS) == 0) {
            return null;
        }
        return new ShaderGpuTimings();
    }

    private ShaderGpuTimings() {
        GL15C.glGenQueries(queries);
    }

    public void beginFrame() {
        frame++;
        while (pending != 0 && GL15C.glGetQueryObjecti(queries[head * 2 + 1], GL15C.GL_QUERY_RESULT_AVAILABLE) != 0) {
            long start = GL33C.glGetQueryObjectui64(queries[head * 2], GL15C.GL_QUERY_RESULT);
            long end = GL33C.glGetQueryObjectui64(queries[head * 2 + 1], GL15C.GL_QUERY_RESULT);
            LogUtils.getLogger().info("Veiled shader GPU frame {} stage {} time {} ns", frames[head], stages[head], end - start);
            head = (head + 1) % CAPACITY;
            pending--;
        }
        if (sampleFrame() && skipped != 0) {
            LogUtils.getLogger().info("Veiled shader GPU timing samples skipped {}", skipped);
            skipped = 0;
        }
    }

    public boolean sampleFrame() {
        return frame % SAMPLE_INTERVAL == 0;
    }

    public void measure(String stage, Runnable render) {
        if (!sampleFrame() || pending == CAPACITY) {
            if (sampleFrame()) skipped++;
            render.run();
            return;
        }

        int index = (head + pending) % CAPACITY;
        GL33C.glQueryCounter(queries[index * 2], GL33C.GL_TIMESTAMP);
        try {
            render.run();
        } finally {
            GL33C.glQueryCounter(queries[index * 2 + 1], GL33C.GL_TIMESTAMP);
            stages[index] = stage;
            frames[index] = frame;
            pending++;
        }
    }

    public void recordCpu(String stage, long elapsed) {
        LogUtils.getLogger().info("Veiled shader CPU frame {} stage {} time {} ns", frame, stage, elapsed);
    }

    @Override
    public void close() {
        GL15C.glDeleteQueries(queries);
    }
}
