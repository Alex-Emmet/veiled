package net.methanium.veiled.telemetry;

import java.util.HexFormat;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

public record TraceLink(UUID traceId, String spanId, String parentSpanId) {
    private static final Pattern SPAN = Pattern.compile("[0-9a-f]{16}");

    public TraceLink {
        Objects.requireNonNull(traceId);
        if (traceId.getMostSignificantBits() == 0 && traceId.getLeastSignificantBits() == 0)
            throw new IllegalArgumentException("Empty trace identity");
        validateSpan(spanId);
        if (parentSpanId != null) validateSpan(parentSpanId);
        if (spanId.equals(parentSpanId)) throw new IllegalArgumentException("Self-parented span");
    }

    public static TraceLink root() { return new TraceLink(UUID.randomUUID(), nextSpan(), null); }

    public TraceLink child() {
        String child;
        do { child = nextSpan(); } while (child.equals(spanId));
        return new TraceLink(traceId, child, spanId);
    }

    private static String nextSpan() { return HexFormat.of().toHexDigits(UUID.randomUUID().getLeastSignificantBits()); }

    private static void validateSpan(String value) {
        if (value == null || !SPAN.matcher(value).matches() || value.equals("0000000000000000"))
            throw new IllegalArgumentException("Invalid span identity");
    }
}
