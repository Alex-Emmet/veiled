package net.methanium.veiled.mixin.client.presentation;

import java.util.UUID;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.game.items.item.model.ItemKind;
import net.methanium.veiled.item.VeiledItems;
import net.methanium.veiled.network.payload.inventory.TuneWavewatcherPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.ScrollWheelHandler;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MouseHandler.class)
abstract class WavewatcherScrollMixin {
    @Shadow @Final private Minecraft minecraft;
    @Unique private final ScrollWheelHandler veiled$tuningWheel = new ScrollWheelHandler();

    @Inject(method = "onScroll", at = @At("HEAD"), cancellable = true)
    private void veiled$tuneWavewatcher(long window, double horizontal, double vertical, CallbackInfo callback) {
        var player = minecraft.player;
        if (window != minecraft.getWindow().handle() || player == null || player.isSpectator()
                || minecraft.gui.screen() != null || minecraft.gui.overlay() != null || !minecraft.hasShiftDown()
                || !Double.isFinite(vertical) || vertical == 0) return;

        var stack = player.getMainHandItem();
        if (VeiledItems.kind(stack.getItem()) != ItemKind.WAVEWATCHER) stack = player.getOffhandItem();
        if (VeiledItems.kind(stack.getItem()) != ItemKind.WAVEWATCHER || !stack.has(VeiledItems.ITEM_INSTANCE)
                || !stack.has(VeiledItems.ITEM_REVISION) || !ClientPlayNetworking.canSend(TuneWavewatcherPayload.TYPE)) return;

        UUID item;
        try {
            item = UUID.fromString(stack.get(VeiledItems.ITEM_INSTANCE));
        } catch (IllegalArgumentException invalidIdentity) {
            return;
        }

        int max = TuneWavewatcherPayload.MAX_STEPS;
        int steps = veiled$tuningWheel.onMouseScroll(0, Math.clamp(vertical, -max, max)).y;
        if (steps != 0)
            ClientPlayNetworking.send(new TuneWavewatcherPayload(item, stack.get(VeiledItems.ITEM_REVISION), steps));
        callback.cancel();
    }
}
