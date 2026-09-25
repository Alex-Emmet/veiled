package net.methanium.veiled.mixin.client;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(InventoryScreen.class)
public abstract class InventoryScreenMixin {
    @Inject(method = "extractBackground", at = @At("TAIL"))
    private void veiled$coverRemovedInventory(GuiGraphicsExtractor graphics, int mouseX, int mouseY,
            float delta, CallbackInfo callback) {
        AbstractContainerScreenAccessor screen = (AbstractContainerScreenAccessor) this;
        graphics.fill(screen.veiled$getLeftPos() + 7, screen.veiled$getTopPos() + 83,
            screen.veiled$getLeftPos() + 169, screen.veiled$getTopPos() + 141, 0xffc6c6c6);
    }
}
