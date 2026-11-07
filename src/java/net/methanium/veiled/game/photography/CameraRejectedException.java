package net.methanium.veiled.game.photography;

import java.util.Objects;

public final class CameraRejectedException extends IllegalStateException {
    private final CameraRejectionReason reason;

    public CameraRejectedException(CameraRejectionReason reason) {
        super(Objects.requireNonNull(reason).name());
        this.reason = reason;
    }

    public CameraRejectionReason reason() { return reason; }
}
