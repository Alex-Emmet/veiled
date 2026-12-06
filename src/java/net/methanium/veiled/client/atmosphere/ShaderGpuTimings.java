package net.methanium.veiled.client.atmosphere;

import com.mojang.logging.LogUtils;
import net.methanium.veiled.client.atmosphere.scene.ClientRenderView;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL33C;

public final class ShaderGpuTimings implements AutoCloseable {
    private static final int CAPACITY = 24;
    private static final int SAMPLE_INTERVAL = 30;
    private static long nextPipeline;

    private final Thread owner = Thread.currentThread();
    private final long pipeline = ++nextPipeline;
    private final QueryRing world = new QueryRing("world", CAPACITY);
    private final QueryRing details = new QueryRing("group", CAPACITY);
    private final QueryRing passes = new QueryRing("pass", 128);
    private long frame;
    private long view;
    private int opticalEpoch;
    private boolean inWorld, closed;

    public static ShaderGpuTimings create() {
        if (!Boolean.getBoolean("veiled.shader.timings") || !GL.getCapabilities().OpenGL33
                || GL15C.glGetQueryi(GL33C.GL_TIMESTAMP, GL15C.GL_QUERY_COUNTER_BITS) == 0) {
            return null;
        }
        return new ShaderGpuTimings();
    }

    private ShaderGpuTimings() {}

    public long pipeline() {
        return pipeline;
    }

    public boolean beginWorld() {
        checkThread();
        if (closed || inWorld) return false;
        inWorld = true;
        frame++;
        world.poll();
        details.poll();
        passes.poll();
        if (sampleFrame()) {
            view = ClientRenderView.serial();
            opticalEpoch = ClientShaderHistory.opticalEpoch();
            world.begin("world");
        }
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
        if (sampleFrame()) details.begin(stage);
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
        boolean started = sampleFrame() && ring.begin(stage);
        boolean complete = false;
        try {
            render.run();
            complete = true;
        } finally {
            if (started) ring.end(complete);
        }
    }

    public void recordCpu(String stage, long elapsed) {
        recordCpu(stage, elapsed, null, 0);
    }

    public void recordCpu(String stage, long elapsed, String workUnit, long work) {
        record("cpu", stage, elapsed, frame, view, opticalEpoch, workUnit, work);
        LogUtils.getLogger().info("Veiled shader CPU frame {} stage {} time {} ns", frame, stage, elapsed);
    }

    private void record(String scope, String stage, long elapsed, long sampledFrame, long sampledView, int sampledEpoch,
            String workUnit, long work) {
        var event = new ShaderTimingEvent();
        if (!event.isEnabled()) return;

        event.pipeline = pipeline;
        event.frame = sampledFrame;
        event.view = sampledView;
        event.opticalEpoch = sampledEpoch;
        event.scope = scope;
        event.stage = stage;
        event.elapsedNanos = elapsed;
        event.workUnit = workUnit;
        event.work = work;
        event.commit();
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

    private final class QueryRing {
        private final String scope;
        private final int[] queries;
        private final String[] stages;
        private final long[] frames;
        private final long[] views;
        private final int[] epochs;
        private int head, pending, skipped, aborted;
        private int open = -1;

        QueryRing(String scope, int capacity) {
            this.scope = scope;
            queries = new int[capacity * 2];
            stages = new String[capacity];
            frames = new long[capacity];
            views = new long[capacity];
            epochs = new int[capacity];
            GL15C.glGenQueries(queries);
        }

        boolean begin(String stage) {
            if (open >= 0 || pending == stages.length) {
                skipped++;
                return false;
            }
            open = (head + pending++) % stages.length;
            stages[open] = stage;
            frames[open] = frame;
            views[open] = view;
            epochs[open] = opticalEpoch;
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
                    long elapsed = end - start;
                    record(scope, stages[head], elapsed, frames[head], views[head], epochs[head], null, 0);
                    LogUtils.getLogger().info("Veiled shader GPU frame {} stage {} time {} ns", frames[head], stages[head], elapsed);
                }
                head = (head + 1) % stages.length;
                pending--;
            }
            reportLoss(0);
        }

        private void reportLoss(int unread) {
            if (skipped == 0 && aborted == 0 && unread == 0) return;

            var event = new ShaderTimingLossEvent();
            if (event.isEnabled()) {
                event.pipeline = pipeline;
                event.frame = frame;
                event.scope = scope;
                event.skipped = skipped;
                event.aborted = aborted;
                event.unread = unread;
                event.commit();
            }
            LogUtils.getLogger().info("Veiled shader GPU {} timing samples skipped {}, aborted {}, unread {}",
                scope, skipped, aborted, unread);
            skipped = aborted = 0;
        }

        void close() {
            poll();
            int unread = 0;
            for (int i = 0; i < pending; i++) {
                if (stages[(head + i) % stages.length] != null) unread++;
            }
            reportLoss(unread);
            GL15C.glDeleteQueries(queries);
        }
    }
}
