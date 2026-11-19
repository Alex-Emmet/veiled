package net.methanium.veiled.mixin.observer;

import net.methanium.veiled.server.observer.*;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.methanium.veiled.server.observer.ObserverInteractionPolicy;
import net.methanium.veiled.server.observer.ObserverMaintenancePolicy;
import net.methanium.veiled.server.ServerRuntime;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerPlayerGameMode;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Final;

@Mixin(ServerPlayerGameMode.class)
public abstract class ObserverMaintenanceMixin {
    @Shadow @Final protected ServerPlayer player;

    @WrapMethod(method = "destroyBlock")
    private boolean veiled$edit(BlockPos pos, Operation<Boolean> original) {
        var manager = ServerRuntime.find(player.level().getServer());
        if (manager != null && !manager.worldAccess().canModifyWorld(player)) return false;
        return ObserverMaintenancePolicy.perform(player, () -> original.call(pos));
    }

    @WrapMethod(method = "useItemOn")
    private InteractionResult veiled$useBlock(ServerPlayer player, Level level, ItemStack stack,
            InteractionHand hand, BlockHitResult hit, Operation<InteractionResult> original) {
        var manager = ServerRuntime.find(player.level().getServer());
        if (manager != null && !ObserverInteractionPolicy.mayInteract(player, manager)) {
            manager.observerInteractions().portalFeedback().sendIfApplicable(player, hit.getBlockPos());
            return InteractionResult.FAIL;
        }
        return ObserverMaintenancePolicy.perform(player, () -> original.call(player, level, stack, hand, hit));
    }

    @WrapMethod(method = "useItem")
    private InteractionResult veiled$useItem(ServerPlayer player, Level level, ItemStack stack,
            InteractionHand hand, Operation<InteractionResult> original) {
        var manager = ServerRuntime.find(player.level().getServer());
        if (manager != null && manager.observerReferences().mayUse(player, hand)) return InteractionResult.SUCCESS;
        if (manager != null && !ObserverInteractionPolicy.mayInteract(player, manager)) return InteractionResult.FAIL;
        return ObserverMaintenancePolicy.perform(player, () -> original.call(player, level, stack, hand));
    }
}
