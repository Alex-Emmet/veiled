package net.methanium.veiled.server.connection;

import java.util.Optional;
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

    long veiled$connectionGeneration(ServerPlayer player);

    Optional<PlayerSaveReceipt> veiled$submit(ServerPlayer player, SavePurpose purpose);
}
