package net.methanium.veiled.map;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

public interface WorldManager {
    ServerLevel requireLoaded(String levelId);

    void teleportEditor(ServerPlayer player, MapDefinition map);

    MapDefinition createMapWorkspace(String id, String displayName, ServerLevel level);

    default boolean supportsDynamicWorlds() { return false; }
}
