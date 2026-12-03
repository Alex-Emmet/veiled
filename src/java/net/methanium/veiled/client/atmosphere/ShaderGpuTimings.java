package net.methanium.veiled.client.atmosphere;

import com.mojang.logging.LogUtils;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL33C;

public final class ShaderGpuTimings implements AutoCloseable {
    private static final int CAPACITY = 24;
    private static final int SAMPLE_INTERVAL = 30;

    private final Thread owner = Thread.currentThread();
    private final QueryRing world = new QueryRing(CAPACITY);
    private final QueryRing details = new QueryRing(CAPACITY);
    private final QueryRing passes = new QueryRing(128);
    private long frame;
    private boolean inWorld, closed;

    public static ShaderGpuTimings create() {
        if (!Boolean.getBoolean("veiled.shader.timings") || !GL.getCapabilities().OpenGL33
                || GL15C.glGetQueryi(GL33C.GL_TIMESTAMP, GL15C.GL_QUERY_COUNTER_BITS) == 0) {
            return null;
        }
        return new ShaderGpuTimings();
    }

    private ShaderGpuTimings() {}

    public boolean beginWorld() {
        checkThread();
        if (closed || inWorld) return false;
        inWorld = true;
        frame++;
        world.poll();
        details.poll();
        passes.poll();
        if (sampleFrame()) world.begin("world", frame);
        return true;
    }

    public void endWorld(boolean complete) {
        checkThread();
        if (!inWorld) return;
        details.end(false);
        passes.end(false);
        world.end(complete);
        inWorld = false;
    }

    public boolean sampleFrame() {
        return inWorld && frame % SAMPLE_INTERVAL == 0;
    }

    public void beginDetail(String stage) {
        checkThread();
        if (sampleFrame()) details.begin(stage, frame);
    }

    public void endDetail() {
        checkThread();
        details.end(true);
    }

    public void measure(String stage, Runnable render) {
        measure(details, stage, render);
    }

    public void measurePass(String stage, Runnable render) {
        measure(passes, stage, render);
    }

    private void measure(QueryRing ring, String stage, Runnable render) {
        checkThread();
        boolean started = sampleFrame() && ring.begin(stage, frame);
        boolean complete = false;
        try {
            render.run();
            complete = true;
        } finally {
            if (started) ring.end(complete);
        }
    }

    public void recordCpu(String stage, long elapsed) {
        LogUtils.getLogger().info("Veiled shader CPU frame {} stage {} time {} ns", frame, stage, elapsed);
    }

    private void checkThread() {
        if (owner != Thread.currentThread()) throw new IllegalStateException("GPU timings require the render thread");
    }

    @Override
    public void close() {
        checkThread();
        if (closed) return;
        endWorld(false);
        closed = true;
        world.close();
        details.close();
        passes.close();
    }

    private static final class QueryRing {
        private final int[] queries;
        private final String[] stages;
        private final long[] frames;
        private int head, pending, skipped, aborted;
        private int open = -1;

        QueryRing(int capacity) {
            queries = new int[capacity * 2];
            stages = new String[capacity];
            frames = new long[capacity];
            GL15C.glGenQueries(queries);
        }

        boolean begin(String stage, long frame) {
            if (open >= 0 || pending == stages.length) {
                skipped++;
                return false;
            }
            open = (head + pending++) % stages.length;
            stages[open] = stage;
            frames[open] = frame;
            GL33C.glQueryCounter(queries[open * 2], GL33C.GL_TIMESTAMP);
            return true;
        }

        void end(boolean complete) {
            if (open < 0) return;
            GL33C.glQueryCounter(queries[open * 2 + 1], GL33C.GL_TIMESTAMP);
            if (!complete) {
                stages[open] = null;
                aborted++;
            }
            open = -1;
        }

        void poll() {
            while (pending != 0 && head != open
                    && GL15C.glGetQueryObjecti(queries[head * 2 + 1], GL15C.GL_QUERY_RESULT_AVAILABLE) != 0) {
                if (stages[head] != null) {
                    long start = GL33C.glGetQueryObjectui64(queries[head * 2], GL15C.GL_QUERY_RESULT);
                    long end = GL33C.glGetQueryObjectui64(queries[head * 2 + 1], GL15C.GL_QUERY_RESULT);
                    LogUtils.getLogger().info("Veiled shader GPU frame {} stage {} time {} ns", frames[head], stages[head], end - start);
                }
                head = (head + 1) % stages.length;
                pending--;
            }
            if (skipped != 0 || aborted != 0) {
                LogUtils.getLogger().info("Veiled shader GPU timing samples skipped {}, aborted {}", skipped, aborted);
                skipped = aborted = 0;
            }
        }

        void close() {
            GL15C.glDeleteQueries(queries);
        }
    }
}
