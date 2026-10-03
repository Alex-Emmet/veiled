package net.methanium.veiled.server;

import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.minecraft.server.level.ServerPlayer;

public final class PlayerRestrictionHooks {
    private PlayerRestrictionHooks() {}

    public static void register() {
        PlayerBlockBreakEvents.BEFORE.register((level, player, pos, state, blockEntity) -> {
            if (!(player instanceof ServerPlayer serverPlayer)) return true;
            return ServerRuntime.get(serverPlayer.level().getServer()).canModifyWorld(serverPlayer);
        });
    }

}
