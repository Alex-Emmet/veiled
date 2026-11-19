package net.methanium.veiled.mixin.persistence;

import net.minecraft.server.players.PlayerList;
import net.minecraft.world.level.storage.PlayerDataStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * PlayerList#playerIo has no public accessor in Minecraft 26.3
 * (there is no PlayerList#getPlayerIo()), so this accessor must stay.
 */
@Mixin(PlayerList.class)
public interface PlayerListDataAccess {
    @Accessor("playerIo")
    PlayerDataStorage veiled$playerDataStorage();
}
