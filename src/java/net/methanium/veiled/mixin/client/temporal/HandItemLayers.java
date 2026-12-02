package net.methanium.veiled.mixin.client.temporal;

import net.minecraft.client.renderer.item.ItemStackRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ItemStackRenderState.class)
public interface HandItemLayers {
    @Accessor("activeLayerCount")
    int veiled$activeLayerCount();
}
