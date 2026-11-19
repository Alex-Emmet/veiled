package net.methanium.veiled.mixin.observer;

import net.methanium.veiled.server.observer.*;

import net.methanium.veiled.server.observer.ObserverInteractionPolicy;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Player.class)
public abstract class ObserverPlayerMixin {
    @Inject(method = "touch", at = @At("HEAD"), cancellable = true)
    private void veiled$noObserverPickup(Entity entity, CallbackInfo callback) {
        if (ObserverInteractionPolicy.ordinary((Entity) (Object) this)) callback.cancel();
    }
}
