package net.methanium.veiled.client.item;

import java.util.UUID;

/** Client-side viewfinder state. Server exposure records remain authoritative. */
public final class CameraController {
    private final UUID matchId;
    private final UUID cameraId;
    private final double minimumFocalLengthMm;
    private final double maximumFocalLengthMm;
    private double focalLengthMm;
    private UUID pendingExposureId;
    private boolean awaitingExposureId;

    public CameraController(UUID matchId, UUID cameraId, double minimumFocalLengthMm, double maximumFocalLengthMm) {
        this(matchId, cameraId, minimumFocalLengthMm, maximumFocalLengthMm, minimumFocalLengthMm);
    }

    public CameraController(UUID matchId, UUID cameraId, double minimumFocalLengthMm, double maximumFocalLengthMm,
            double initialFocalLengthMm) {
        if (matchId == null || cameraId == null || !Double.isFinite(minimumFocalLengthMm)
                || !Double.isFinite(maximumFocalLengthMm) || minimumFocalLengthMm <= 0
                || maximumFocalLengthMm < minimumFocalLengthMm) {
            throw new IllegalArgumentException("Invalid camera controller configuration");
        }
        this.matchId = matchId;
        this.cameraId = cameraId;
        this.minimumFocalLengthMm = minimumFocalLengthMm;
        this.maximumFocalLengthMm = maximumFocalLengthMm;
        setFocalLength(initialFocalLengthMm);
    }

    public void scroll(double steps) { setFocalLength(focalLengthMm + steps); }

    public void setFocalLength(double focalLengthMm) {
        if (!Double.isFinite(focalLengthMm)) throw new IllegalArgumentException("Invalid focal length");
        this.focalLengthMm = Math.clamp(focalLengthMm, minimumFocalLengthMm, maximumFocalLengthMm);
    }

    public void reserveExposure() {
        if (exposurePending()) throw new IllegalStateException("Exposure is already pending");
        awaitingExposureId = true;
    }

    public void exposureGranted(UUID exposureId) {
        if (!awaitingExposureId || exposureId == null) throw new IllegalStateException("No exposure request is pending");
        awaitingExposureId = false;
        pendingExposureId = exposureId;
    }

    public void exposureFinished(UUID exposureId) {
        if (pendingExposureId == null || !pendingExposureId.equals(exposureId)) return;
        pendingExposureId = null;
    }

    public void requestFailed() {
        awaitingExposureId = false;
        pendingExposureId = null;
    }

    public UUID matchId() { return matchId; }
    public UUID cameraId() { return cameraId; }
    public double focalLengthMm() { return focalLengthMm; }
    public boolean exposurePending() { return awaitingExposureId || pendingExposureId != null; }
    public UUID pendingExposureId() { return pendingExposureId; }
    public boolean awaitingExposureId() { return awaitingExposureId; }
}
