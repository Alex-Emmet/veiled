package net.methanium.veiled.mixin.client.temporal;

import net.methanium.veiled.client.atmosphere.ClientLanternFrame;
import net.methanium.veiled.client.atmosphere.temporal.ActorTemporalFrame;
import net.methanium.veiled.client.atmosphere.temporal.TemporalItemSubmit;
import net.minecraft.client.renderer.feature.ItemFeatureRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ItemFeatureRenderer.Submit.class)
abstract class ItemMotionSubmitMixin implements TemporalItemSubmit {
    @Unique private ActorTemporalFrame.RenderedItem veiled$item;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void veiled$captureItemIdentity(CallbackInfo ci) {
        veiled$item = ActorTemporalFrame.captureItem();
        ClientLanternFrame.captureWorldItem((ItemFeatureRenderer.Submit) (Object) this);
    }

    @Override
    public ActorTemporalFrame.RenderedItem veiled$renderedItem() {
        return veiled$item;
    }
}
