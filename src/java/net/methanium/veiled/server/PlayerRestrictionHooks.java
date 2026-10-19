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
        net.fabricmc.fabric.api.event.player.UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            if (level instanceof net.minecraft.server.level.ServerLevel serverLevel
                    && net.methanium.veiled.map.EditorWorldMutationTracker.protectedForSave(serverLevel))
                return net.minecraft.world.InteractionResult.FAIL;
            return net.minecraft.world.InteractionResult.PASS;
        });
        net.fabricmc.fabric.api.event.player.UseItemCallback.EVENT.register((player, level, hand) ->
            level instanceof net.minecraft.server.level.ServerLevel serverLevel
                && net.methanium.veiled.map.EditorWorldMutationTracker.protectedForSave(serverLevel)
                ? net.minecraft.world.InteractionResult.FAIL : net.minecraft.world.InteractionResult.PASS);
        net.fabricmc.fabric.api.event.player.UseEntityCallback.EVENT.register((player, level, hand, entity, hit) ->
            level instanceof net.minecraft.server.level.ServerLevel serverLevel
                && net.methanium.veiled.map.EditorWorldMutationTracker.protectedForSave(serverLevel)
                ? net.minecraft.world.InteractionResult.FAIL : net.minecraft.world.InteractionResult.PASS);
        net.fabricmc.fabric.api.event.player.AttackEntityCallback.EVENT.register((player, level, hand, entity, hit) ->
            level instanceof net.minecraft.server.level.ServerLevel serverLevel
                && net.methanium.veiled.map.EditorWorldMutationTracker.protectedForSave(serverLevel)
                ? net.minecraft.world.InteractionResult.FAIL : net.minecraft.world.InteractionResult.PASS);
    }

}
