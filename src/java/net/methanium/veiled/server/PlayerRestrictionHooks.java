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
        PlayerBlockBreakEvents.AFTER.register((level, player, pos, state, blockEntity) -> {
            if (player instanceof ServerPlayer serverPlayer) markEditorChanged(serverPlayer);
        });
        net.fabricmc.fabric.api.event.player.UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            if (player instanceof ServerPlayer serverPlayer) markEditorChanged(serverPlayer);
            return net.minecraft.world.InteractionResult.PASS;
        });
    }

    private static void markEditorChanged(ServerPlayer player) {
        GameManager manager = ServerRuntime.find(player.level().getServer());
        if (manager != null && manager.canModifyEditorWorld(player)) manager.markEditorWorldChanged(player);
    }

}
