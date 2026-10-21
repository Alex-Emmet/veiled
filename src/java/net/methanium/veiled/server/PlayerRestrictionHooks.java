package net.methanium.veiled.server;

import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.network.chat.Component;

public final class PlayerRestrictionHooks {
    private PlayerRestrictionHooks() {}

    public static void register() {
        PlayerBlockBreakEvents.BEFORE.register((level, player, pos, state, blockEntity) -> {
            if (!(player instanceof ServerPlayer serverPlayer)) return true;
            return ServerRuntime.get(serverPlayer.level().getServer()).canModifyWorld(serverPlayer);
        });
        net.fabricmc.fabric.api.event.player.UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            if (!(level instanceof ServerLevel serverLevel)) return InteractionResult.PASS;
            if (net.methanium.veiled.map.EditorWorldMutationTracker.protectedForSave(serverLevel)) return InteractionResult.FAIL;
            if (!(player instanceof ServerPlayer serverPlayer)) return InteractionResult.PASS;
            BlockPos pos = hit.getBlockPos();
            var state = level.getBlockState(pos);
            if (!requiresPortalAuthorization(state)) return InteractionResult.PASS;
            if (ServerRuntime.get(serverLevel.getServer()).mayUseMatchPortal(serverPlayer, serverLevel, pos))
                return InteractionResult.PASS;
            serverPlayer.sendOverlayMessage(Component.translatable("message.veiled.portal.access_denied"));
            return InteractionResult.FAIL;
        });
        net.fabricmc.fabric.api.event.player.UseItemCallback.EVENT.register((player, level, hand) ->
            level instanceof net.minecraft.server.level.ServerLevel serverLevel
                && net.methanium.veiled.map.EditorWorldMutationTracker.protectedForSave(serverLevel)
                ? net.minecraft.world.InteractionResult.FAIL : net.minecraft.world.InteractionResult.PASS);
        net.fabricmc.fabric.api.event.player.UseEntityCallback.EVENT.register((player, level, hand, entity, hit) ->
            level instanceof net.minecraft.server.level.ServerLevel serverLevel
                && net.methanium.veiled.map.EditorWorldMutationTracker.protectedForSave(serverLevel)
                ? net.minecraft.world.InteractionResult.FAIL : net.minecraft.world.InteractionResult.PASS);
        net.fabricmc.fabric.api.event.player.AttackEntityCallback.EVENT.register((player, level, hand, entity, hit) -> {
            if (entity instanceof ServerPlayer target && !target.canHarmPlayer(player)) return InteractionResult.FAIL;
            return level instanceof ServerLevel serverLevel
                && net.methanium.veiled.map.EditorWorldMutationTracker.protectedForSave(serverLevel)
                ? InteractionResult.FAIL : InteractionResult.PASS;
        });
        net.fabricmc.fabric.api.event.player.AttackBlockCallback.EVENT.register((player, level, hand, pos, direction) -> {
            if (player.isSpectator() || player.mayBuild()
                    || !(level.getBlockState(pos).getBlock() instanceof DoorBlock)) return InteractionResult.PASS;
            if (player instanceof ServerPlayer serverPlayer) {
                ServerRuntime.get(serverPlayer.level().getServer()).knockOnMatchDoor(serverPlayer, pos);
            }
            // SUCCESS forwards adventure-mode clicks to the server before vanilla rejects block breaking.
            return InteractionResult.SUCCESS;
        });
    }

    public static boolean requiresPortalAuthorization(BlockState state) {
        return isManuallyOperablePortal(state)
            && !(state.hasProperty(BlockStateProperties.POWERED) && state.getValue(BlockStateProperties.POWERED));
    }

    private static boolean isManuallyOperablePortal(BlockState state) {
        if (state.getBlock() instanceof DoorBlock door) return door.type().canOpenByHand();
        if (state.getBlock() instanceof TrapDoorBlock trapdoor)
            return ((net.methanium.veiled.mixin.TrapDoorBlockAccess) trapdoor).veiled$type().canOpenByHand();
        return state.getBlock() instanceof FenceGateBlock;
    }

}
