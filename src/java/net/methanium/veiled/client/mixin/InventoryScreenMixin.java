package net.methanium.veiled.mixin;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(InventoryScreen.class)
public abstract class InventoryScreenMixin {
    @Shadow
    protected int leftPos;
    @Shadow
    protected int topPos;

    @Inject(method = "extractBackground", at = @At("TAIL"))
    private void veiled$coverRemovedInventory(GuiGraphicsExtractor graphics, int mouseX, int mouseY,
            float delta, CallbackInfo callback) {
        graphics.fill(leftPos + 7, topPos + 83, leftPos + 169, topPos + 141, 0xffc6c6c6);
    }
}
