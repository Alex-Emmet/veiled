package net.methanium.veiled.telemetry;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;

/** An owned, bounded stack representation. Throwable messages and suppressed exceptions are excluded. */
public record SanitizedFailure(List<Cause> causes, boolean truncated) {
    public static final int MAX_CAUSES = 6;
    public static final int MAX_FRAMES_PER_CAUSE = 48;
    public record Frame(String declaringClass, String method, String sourceFile, int line) {}
    public record Cause(String type, List<Frame> frames) {
        public Cause { frames = List.copyOf(frames); }
    }

    public SanitizedFailure { causes = List.copyOf(causes); }

    @SuppressWarnings("removal")
    public static boolean isJvmFatal(Throwable failure) {
        return failure instanceof VirtualMachineError || failure instanceof ThreadDeath;
    }

    public static boolean expected(Throwable failure) {
        Throwable current = failure;
        var seen = Collections.newSetFromMap(new IdentityHashMap<Throwable, Boolean>());
        for (int depth = 0; current != null && depth < MAX_CAUSES && seen.add(current); depth++) {
            if (current instanceof InterruptedException || current instanceof CancellationException)
                return true;
            if (!(current instanceof CompletionException || current instanceof ExecutionException)) break;
            current = current.getCause();
        }
        return false;
    }

    public static SanitizedFailure capture(Throwable failure) {
        List<Cause> causes = new ArrayList<>();
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        Throwable current = failure;
        boolean truncated = false;
        while (current != null && causes.size() < MAX_CAUSES && seen.add(current)) {
            StackTraceElement[] stack = current.getStackTrace();
            List<Frame> frames = new ArrayList<>(Math.min(stack.length, MAX_FRAMES_PER_CAUSE));
            for (int i = 0; i < Math.min(stack.length, MAX_FRAMES_PER_CAUSE); i++) {
                StackTraceElement frame = stack[i];
                frames.add(new Frame(identifier(frame.getClassName()), identifier(frame.getMethodName()),
                    sourceName(frame.getFileName()), frame.getLineNumber()));
            }
            truncated |= stack.length > MAX_FRAMES_PER_CAUSE;
            causes.add(new Cause(identifier(current.getClass().getName()), frames));
            current = current.getCause();
        }
        return new SanitizedFailure(causes, truncated || current != null);
    }

    public record Site(String type, List<String> frames) { }

    public static Site site(Throwable failure) {
        var frames = new ArrayList<String>();
        var stack = failure.getStackTrace();
        for (int i = 0; i < Math.min(8, stack.length); i++)
            frames.add(identifier(stack[i].getClassName()) + "#" + identifier(stack[i].getMethodName()));
        return new Site(identifier(failure.getClass().getName()), List.copyOf(frames));
    }

    public List<TelemetryIncident.Failure> incidentFailures() {
        var result = new ArrayList<TelemetryIncident.Failure>();
        for (var cause : causes.reversed()) {
            var frames = cause.frames().reversed().stream().map(frame ->
                new TelemetryIncident.Frame(frame.declaringClass(), frame.method(), frame.sourceFile(), frame.line())).toList();
            result.add(new TelemetryIncident.Failure(cause.type(), frames));
        }
        return List.copyOf(result);
    }

    private static String identifier(String value) {
        if (value == null || value.isEmpty()) return "unknown";
        // Type/method identifiers only; no arbitrary exception text.
        String bounded = value.substring(0, Math.min(240, value.length()));
        return bounded.replaceAll("[^A-Za-z0-9_.$<>/]", "_");
    }

    private static String sourceName(String value) {
        if (value == null) return "";
        int start = Math.max(value.lastIndexOf('/'), value.lastIndexOf('\\')) + 1;
        String base = value.substring(start);
        return base.matches("[A-Za-z0-9_.$-]{1,120}\\.java") ? base : "";
    }
}
