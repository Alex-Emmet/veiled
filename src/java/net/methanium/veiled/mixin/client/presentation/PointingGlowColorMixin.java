package net.methanium.veiled.mixin.client.presentation;

import net.methanium.veiled.client.hud.*;

import net.minecraft.world.entity.Entity;
import net.methanium.veiled.client.hud.PointingNomination;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Entity.class)
public abstract class PointingGlowColorMixin {
    @Inject(method = "getTeamColor", at = @At("HEAD"), cancellable = true)
    private void veiled$colorPointedPlayer(CallbackInfoReturnable<Integer> callback) {
        Entity entity = (Entity) (Object) this;
        if (PointingNomination.highlighted(entity)) {
            callback.setReturnValue(PointingNomination.highlightColor(entity));
        }
    }
}
