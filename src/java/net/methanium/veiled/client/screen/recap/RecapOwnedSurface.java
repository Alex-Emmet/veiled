package net.methanium.veiled.client.screen.recap;

import net.methanium.veiled.client.setup.*;

import net.methanium.veiled.presentation.recap.model.RecapKey;

public interface RecapOwnedSurface {
    RecapKey recapKey();
    long connectionGeneration();
    default boolean allowedInCurrentRoom() {
        var room = net.methanium.veiled.client.setup.ClientRoomState.view();
        var entry = net.methanium.veiled.client.recap.ClientMatchRecapStore.get(recapKey());
        return connectionGeneration() == net.methanium.veiled.client.recap.ClientMatchRecapStore.generation()
            && net.minecraft.client.Minecraft.getInstance().getConnection() != null
            && room != null && (room.roomEpoch().equals(recapKey().roomEpoch())
                || entry != null && entry.header.purpose() == net.methanium.veiled.network.recap.RecapDeliveryPurpose.ARCHIVE_RESPONSE);
    }
}
