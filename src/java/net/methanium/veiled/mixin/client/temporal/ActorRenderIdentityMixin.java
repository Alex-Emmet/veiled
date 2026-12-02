package net.methanium.veiled.mixin.client.temporal;

import net.methanium.veiled.client.atmosphere.temporal.ActorTemporalFrame;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(EntityRenderDispatcher.class)
abstract class ActorRenderIdentityMixin {
    @Inject(method = "extractEntity", at = @At("RETURN"))
    private <E extends Entity> void veiled$identifyActor(E entity, float partialTick,
            CallbackInfoReturnable<EntityRenderState> callback) {
        ActorTemporalFrame.identify(callback.getReturnValue(), entity);
    }
}
