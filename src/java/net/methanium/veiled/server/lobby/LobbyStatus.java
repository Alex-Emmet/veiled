package net.methanium.veiled.server.lobby;

public record LobbyStatus(Lifecycle lifecycle, String installedRelease,
        String readyRelease, String stableRelease, PublicLobbyCoordinator.Stability stability,
        LobbyPreparationStage stage, long generation) {
    public enum Lifecycle {
        DISABLED, PREPARING, READY, CLEANING, RETRY_WAIT, RECOVERY_REQUIRED, STOPPING, STOPPED
    }

    public String publicReasonKey() {
        return "lobby.veiled.status." + lifecycle.name().toLowerCase(java.util.Locale.ROOT);
    }
}
