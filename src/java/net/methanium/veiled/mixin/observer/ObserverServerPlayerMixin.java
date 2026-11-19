package net.methanium.veiled.mixin.observer;

import net.methanium.veiled.server.observer.*;

import net.methanium.veiled.server.observer.ObserverInteractionPolicy;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ServerPlayer.class)
public abstract class ObserverServerPlayerMixin {
    @Inject(method = "drop(Lnet/minecraft/world/item/ItemStack;ZLnet/minecraft/util/Prediction;)Lnet/minecraft/world/entity/item/ItemEntity;",
        at = @At("HEAD"), cancellable = true)
    private void veiled$noObserverInventoryDrop(net.minecraft.world.item.ItemStack stack, boolean thrown,
            net.minecraft.util.Prediction prediction, CallbackInfoReturnable<net.minecraft.world.entity.item.ItemEntity> callback) {
        if (ObserverInteractionPolicy.ordinary((Entity) (Object) this)) callback.setReturnValue(null);
    }

    @Inject(method = "drop(Z)V", at = @At("HEAD"), cancellable = true)
    private void veiled$noObserverDrop(boolean all, CallbackInfo callback) {
        if (ObserverInteractionPolicy.ordinary((Entity) (Object) this)) callback.cancel();
    }

    @Inject(method = "startRiding", at = @At("HEAD"), cancellable = true)
    private void veiled$noObserverRiding(Entity vehicle, boolean force, boolean triggers, CallbackInfoReturnable<Boolean> callback) {
        if (ObserverInteractionPolicy.ordinary((Entity) (Object) this)) callback.setReturnValue(false);
    }

    @Inject(method = "hurtServer", at = @At("HEAD"), cancellable = true)
    private void veiled$noObserverDamage(ServerLevel level, DamageSource source, float damage, CallbackInfoReturnable<Boolean> callback) {
        if (ObserverInteractionPolicy.ordinary((Entity) (Object) this) || ObserverInteractionPolicy.ordinary(source.getEntity()))
            callback.setReturnValue(false);
    }
}
