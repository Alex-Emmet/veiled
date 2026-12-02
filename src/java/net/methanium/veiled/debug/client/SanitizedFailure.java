package net.methanium.veiled.debug.client;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.List;

/** An owned, bounded stack representation. Throwable messages and suppressed exceptions are excluded. */
public record SanitizedFailure(List<Cause> causes, boolean truncated) {
    public static final int MAX_CAUSES = net.methanium.veiled.telemetry.SanitizedFailure.MAX_CAUSES;
    public static final int MAX_FRAMES_PER_CAUSE = net.methanium.veiled.telemetry.SanitizedFailure.MAX_FRAMES_PER_CAUSE;
    public record Frame(String declaringClass, String method, String sourceFile, int line) {}
    public record Cause(String type, List<Frame> frames) {
        public Cause { frames = List.copyOf(frames); }
    }

    public SanitizedFailure { causes = List.copyOf(causes); }

    public static boolean expected(Throwable failure) {
        return net.methanium.veiled.telemetry.SanitizedFailure.expected(failure);
    }

    public static SanitizedFailure capture(Throwable failure) {
        var snapshot = net.methanium.veiled.telemetry.SanitizedFailure.capture(failure);
        return new SanitizedFailure(snapshot.causes().stream().map(cause -> new Cause(cause.type(),
            cause.frames().stream().map(frame -> new Frame(frame.declaringClass(), frame.method(),
                frame.sourceFile(), frame.line())).toList())).toList(), snapshot.truncated());
    }

    /** Group without messages, player identifiers, line numbers, or release-specific offsets. */
    public String fingerprint(DiagnosticFailurePoint point) {
        StringBuilder value = new StringBuilder(point.name());
        for (Cause cause : causes) {
            value.append('|').append(cause.type());
            cause.frames().stream().limit(8).forEach(frame ->
                value.append('|').append(frame.declaringClass()).append('#').append(frame.method()));
        }
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                .digest(value.toString().getBytes(StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
    }

}
