package net.methanium.veiled.game.session.state;

public record ShutdownProgress(
    boolean worldReleaseReady,
    boolean ancillaryComplete,
    RuntimeException worldFailure,
    RuntimeException ancillaryFailure
) {
    public boolean complete() {
        return worldReleaseReady && ancillaryComplete;
    }
}
