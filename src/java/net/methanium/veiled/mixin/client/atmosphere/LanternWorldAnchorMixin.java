package net.methanium.veiled.mixin.client.atmosphere;

import net.methanium.veiled.client.atmosphere.ClientLanternFrame;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(EntityRenderDispatcher.class)
abstract class LanternWorldAnchorMixin {
    @Inject(method = "extractEntity", at = @At("RETURN"))
    private void veiled$recordAnchor(Entity entity, float partialTick, CallbackInfoReturnable<EntityRenderState> callback) {
        ClientLanternFrame.extractAnchor(entity, callback.getReturnValue());
    }
}
