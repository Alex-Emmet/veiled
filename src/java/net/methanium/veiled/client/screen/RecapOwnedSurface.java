package net.methanium.veiled.client.screen;

import net.methanium.veiled.recap.model.RecapKey;

public interface RecapOwnedSurface {
    RecapKey recapKey();
    long connectionGeneration();
    default boolean allowedInCurrentRoom() {
        var room = net.methanium.veiled.client.ClientRoomState.view();
        return connectionGeneration() == net.methanium.veiled.client.recap.ClientMatchRecapStore.generation()
            && net.minecraft.client.Minecraft.getInstance().getConnection() != null
            && room != null && room.roomEpoch().equals(recapKey().roomEpoch());
    }
}
