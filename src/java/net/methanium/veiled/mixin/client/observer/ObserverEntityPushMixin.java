package net.methanium.veiled.mixin.client.observer;

import net.methanium.veiled.client.session.*;

import net.methanium.veiled.client.session.ClientAudienceState;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Entity.class)
public abstract class ObserverEntityPushMixin {
    @Inject(method = "push(Lnet/minecraft/world/entity/Entity;)V", at = @At("HEAD"), cancellable = true)
    private void veiled$predictNoObserverPush(Entity other, CallbackInfo callback) {
        var entity = (Entity) (Object) this;
        if (entity.level().isClientSide() && (ClientAudienceState.isOrdinaryObserver(entity.getUUID())
                || ClientAudienceState.isOrdinaryObserver(other.getUUID()))) callback.cancel();
    }
}
