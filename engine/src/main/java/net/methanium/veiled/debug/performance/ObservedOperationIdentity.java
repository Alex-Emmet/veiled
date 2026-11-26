package net.methanium.veiled.debug.performance;

import java.util.HexFormat;
import java.util.Objects;
import java.util.UUID;

public record ObservedOperationIdentity(UUID operationId, UUID traceId, String spanId, String parentSpanId) {
    public ObservedOperationIdentity {
        Objects.requireNonNull(operationId);
        Objects.requireNonNull(traceId);
        if (!validSpan(spanId) || parentSpanId != null && (!validSpan(parentSpanId) || parentSpanId.equals(spanId)))
            throw new IllegalArgumentException("Invalid operation trace");
    }

    public static ObservedOperationIdentity root() {
        return root(UUID.randomUUID());
    }

    public static ObservedOperationIdentity root(UUID operation) {
        return new ObservedOperationIdentity(operation, UUID.randomUUID(), span(), null);
    }

    public ObservedOperationIdentity child() {
        String child;
        do { child = span(); } while (child.equals(spanId));
        return new ObservedOperationIdentity(UUID.randomUUID(), traceId, child, spanId);
    }

    private static boolean validSpan(String value) { return value != null && value.matches("[0-9a-f]{16}") && !value.equals("0000000000000000"); }
    private static String span() { return HexFormat.of().toHexDigits(UUID.randomUUID().getLeastSignificantBits()); }
}
