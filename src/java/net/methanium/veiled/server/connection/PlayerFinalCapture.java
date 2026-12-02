package net.methanium.veiled.server.connection;

public final class PlayerFinalCapture {
    private final PlayerPersistenceCoordinator.Reservation reservation;
    public boolean placed;
    public boolean removing;

    public PlayerFinalCapture(PlayerPersistenceCoordinator.Reservation reservation) {
        this.reservation = reservation;
    }

    public PlayerPersistenceCoordinator.Reservation reservation() { return reservation; }
}
