package net.methanium.veiled.debug.performance;

public final class PerformanceTimer {
    private PerformanceTimer() {}
    public interface Scope extends AutoCloseable { @Override void close(); }
    public static Scope start(PerformanceStage stage) { return start(PerformanceRegistry.shared, stage); }
    public static Scope start(PerformanceRegistry registry, PerformanceStage stage) {
        long started = System.nanoTime();
        return () -> registry.record(stage, System.nanoTime() - started);
    }
    public static <T> T measure(PerformanceStage stage, java.util.concurrent.Callable<T> work) throws Exception {
        var event = new PerformanceJfrEvent();
        event.stage = stage.name();
        event.begin();
        try (var ignored = start(stage)) {
            T result = work.call();
            event.outcome = "success";
            return result;
        } catch (Throwable error) {
            event.outcome = "failure";
            throw error;
        } finally {
            event.end();
            if (event.shouldCommit()) event.commit();
        }
    }
}
