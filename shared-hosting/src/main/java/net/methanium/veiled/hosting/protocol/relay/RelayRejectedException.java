package net.methanium.veiled.hosting.protocol.relay;

import java.io.IOException;
import java.util.UUID;

/** A semantic rejection does not end the control connection or revoke its room. */
public final class RelayRejectedException extends IOException {
    private final String code;
    private final long retryAfterMillis;
    private final UUID operationId;

    public RelayRejectedException(String code, long retryAfterMillis, UUID operationId) {
        super("Relay operation rejected: " + code);
        this.code = code; this.retryAfterMillis = retryAfterMillis; this.operationId = operationId;
    }
    public String code() { return code; }
    public long retryAfterMillis() { return retryAfterMillis; }
    public UUID operationId() { return operationId; }
}
