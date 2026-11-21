package net.methanium.veiled.server.lobby;

public record LobbyStatus(Lifecycle lifecycle, String selectedRelease, String installedRelease,
        String readyRelease, LobbyPreparationStage stage, long generation) {
    public enum Lifecycle {
        DISABLED, PREPARING, READY, CLEANING, RETRY_WAIT, RECOVERY_REQUIRED, STOPPING, STOPPED
    }

    public String publicReasonKey() {
        return "lobby.veiled.status." + lifecycle.name().toLowerCase(java.util.Locale.ROOT);
    }
}
