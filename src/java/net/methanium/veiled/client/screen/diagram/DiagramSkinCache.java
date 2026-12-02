package net.methanium.veiled.client.screen.diagram;

import net.methanium.veiled.client.screen.*;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.world.entity.player.PlayerSkin;

final class DiagramSkinCache {
    private final Map<UUID, PlayerSkin> cache = new HashMap<>();

    PlayerSkin skin(Minecraft minecraft, UUID playerId) {
        if (minecraft.getConnection() != null) {
            PlayerInfo info = minecraft.getConnection().getPlayerInfo(playerId);
            if (info != null) {
                PlayerSkin skin = info.getSkin();
                cache.put(playerId, skin);
                return skin;
            }
        }
        return cache.computeIfAbsent(playerId, DefaultPlayerSkin::get);
    }
}
