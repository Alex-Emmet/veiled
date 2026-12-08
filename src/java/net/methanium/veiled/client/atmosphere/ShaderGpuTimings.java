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

    public Capture beginCapture() {
        return sampleFrame() ? new Capture(frame, ClientRenderView.serial(), ClientShaderHistory.opticalEpoch()) : null;
    }

    public final class Capture {
        private final long sampledFrame, sampledView;
        private final int sampledEpoch;

        private Capture(long sampledFrame, long sampledView, int sampledEpoch) {
            this.sampledFrame = sampledFrame;
            this.sampledView = sampledView;
            this.sampledEpoch = sampledEpoch;
        }

        public void admission(long limitNanos, int actorLimit, long transferLimitBytes) {
            var event = event("capture", "admission", 0, sampledFrame, sampledView, sampledEpoch);
            if (!event.isEnabled()) return;

            event.limitNanos = limitNanos;
            event.actorLimit = actorLimit;
            event.transferLimitBytes = transferLimitBytes;
            event.commit();
        }

        public void completion(long elapsedNanos, long limitNanos, long overshootNanos, String crossingPhase,
                boolean complete, int actorsAdmitted, int actorsNotAdmitted, int transferDenied,
                long bytesReserved, long bytesSubmitted, long actorBytesUnconfirmed, String status) {
            var event = event("capture", "completion", elapsedNanos, sampledFrame, sampledView, sampledEpoch);
            if (event.isEnabled()) {
                event.limitNanos = limitNanos;
                event.overshootNanos = overshootNanos;
                event.crossingPhase = crossingPhase;
                event.complete = complete;
                event.actorsAdmitted = actorsAdmitted;
                event.actorsNotAdmitted = actorsNotAdmitted;
                event.transferDenied = transferDenied;
                event.bytesReserved = bytesReserved;
                event.bytesSubmitted = bytesSubmitted;
                event.actorBytesUnconfirmed = actorBytesUnconfirmed;
                event.status = status;
                event.commit();
            }
            LogUtils.getLogger().info(
                "Veiled optical capture frame {} view {} epoch {} complete={} elapsed={} ns limit={} ns overshoot={} ns phase={} "
                    + "actorsAdmitted={} actorsNotAdmitted={} transferDenied={} bytesReserved={} bytesSubmitted={} actorBytesUnconfirmed={} {}",
                sampledFrame, sampledView, sampledEpoch, complete, elapsedNanos, limitNanos, overshootNanos,
                crossingPhase, actorsAdmitted, actorsNotAdmitted, transferDenied, bytesReserved, bytesSubmitted,
                actorBytesUnconfirmed, status);
        }

        public void phase(String phase, long elapsedNanos) {
            record("capture phase", phase, elapsedNanos, sampledFrame, sampledView, sampledEpoch, null, 0);
        }
    }

    private void record(String scope, String stage, long elapsed, long sampledFrame, long sampledView, int sampledEpoch,
            String workUnit, long work) {
        var event = event(scope, stage, elapsed, sampledFrame, sampledView, sampledEpoch);
        if (!event.isEnabled()) return;

        event.workUnit = workUnit;
        event.work = work;
        event.commit();
    }

    private ShaderTimingEvent event(String scope, String stage, long elapsed, long sampledFrame, long sampledView,
            int sampledEpoch) {
        var event = new ShaderTimingEvent();
        event.pipeline = pipeline;
        event.frame = sampledFrame;
        event.view = sampledView;
        event.opticalEpoch = sampledEpoch;
        event.scope = scope;
        event.stage = stage;
        event.elapsedNanos = elapsed;
        return event;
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
