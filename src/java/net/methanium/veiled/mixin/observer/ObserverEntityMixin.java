package net.methanium.veiled.mixin.observer;

import net.methanium.veiled.server.observer.*;

import net.methanium.veiled.server.observer.ObserverInteractionPolicy;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Entity.class)
public abstract class ObserverEntityMixin {
    @Inject(method = "push(Lnet/minecraft/world/entity/Entity;)V", at = @At("HEAD"), cancellable = true)
    private void veiled$noObserverPush(Entity other, CallbackInfo callback) {
        if (ObserverInteractionPolicy.ordinary((Entity) (Object) this) || ObserverInteractionPolicy.ordinary(other)) callback.cancel();
    }

    @Inject(method = "isIgnoringBlockTriggers", at = @At("HEAD"), cancellable = true)
    private void veiled$noObserverTriggers(CallbackInfoReturnable<Boolean> callback) {
        if (ObserverInteractionPolicy.ordinary((Entity) (Object) this)) callback.setReturnValue(true);
    }

    @Inject(method = "canBeHitByProjectile", at = @At("HEAD"), cancellable = true)
    private void veiled$noObserverProjectile(CallbackInfoReturnable<Boolean> callback) {
        if (ObserverInteractionPolicy.ordinary((Entity) (Object) this)) callback.setReturnValue(false);
    }

    @Inject(method = "gameEvent(Lnet/minecraft/core/Holder;Lnet/minecraft/world/entity/Entity;)V", at = @At("HEAD"), cancellable = true)
    private void veiled$noObserverSensor(net.minecraft.core.Holder<net.minecraft.world.level.gameevent.GameEvent> event,
            Entity source, CallbackInfo callback) {
        if (ObserverInteractionPolicy.ordinary((Entity) (Object) this)) callback.cancel();
    }
}
