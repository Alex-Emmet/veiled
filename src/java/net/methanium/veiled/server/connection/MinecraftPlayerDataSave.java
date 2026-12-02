package net.methanium.veiled.server.connection;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.network.Connection;
import net.methanium.veiled.mixin.persistence.PlayerListDataAccess;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.methanium.veiled.server.connection.PlayerPersistenceCoordinator.PlayerSaveReceipt;
import net.methanium.veiled.server.connection.PlayerPersistenceCoordinator.SavePurpose;

public interface MinecraftPlayerDataSave {
    static MinecraftPlayerDataSave forServer(MinecraftServer server) {
        return (MinecraftPlayerDataSave) ((PlayerListDataAccess) server.getPlayerList()).veiled$playerDataStorage();
    }

    PlayerPersistenceCoordinator veiled$persistence();

    boolean veiled$reserve(Connection connection, UUID playerId, int supportedPlayers);
    boolean veiled$claimCapture(Connection connection);
    void veiled$cancelUnplaced(Connection connection);
    void veiled$placed(Connection connection);
    void veiled$removing(ServerPlayer player);
    void veiled$removed(ServerPlayer player);
    boolean veiled$advanceFinalCaptures();
    void veiled$captureShutdownPlayers(List<ServerPlayer> players);
    void veiled$sealFinalCaptures();

    long veiled$connectionGeneration(ServerPlayer player);

    Optional<PlayerSaveReceipt> veiled$submit(ServerPlayer player, SavePurpose purpose);
}
