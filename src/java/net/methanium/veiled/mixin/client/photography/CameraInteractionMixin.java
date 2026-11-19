package net.methanium.veiled.mixin.client.photography;

import net.methanium.veiled.game.items.item.model.*;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(MultiPlayerGameMode.class)
public abstract class CameraInteractionMixin {
    @WrapMethod(method = "useItemOn")
    private InteractionResult veiled$useCameraBeforeBlock(LocalPlayer player, InteractionHand hand,
            BlockHitResult hit, Operation<InteractionResult> original) {
        if (cameraInHand(player, hand)) {
            return ((MultiPlayerGameMode) (Object) this).useItem(player, hand);
        }
        return original.call(player, hand, hit);
    }

    @WrapMethod(method = "interact")
    private InteractionResult veiled$useCameraBeforeEntity(Player player, Entity entity,
            EntityHitResult hit, InteractionHand hand, Operation<InteractionResult> original) {
        if (cameraInHand(player, hand)) {
            return ((MultiPlayerGameMode) (Object) this).useItem(player, hand);
        }
        return original.call(player, entity, hit, hand);
    }

    private static boolean cameraInHand(Player player, InteractionHand hand) {
        return net.methanium.veiled.item.VeiledItems.kind(player.getItemInHand(hand).getItem())
            == net.methanium.veiled.game.items.item.model.ItemKind.CAMERA;
    }
}
