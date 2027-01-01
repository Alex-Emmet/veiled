package net.methanium.veiled.baseline.mixin;

import net.methanium.veiled.baseline.NavigationBaselineProbe;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationPieceFragmentPayload;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(targets = "net.methanium.veiled.client.navigation.ClientNavigationDownloads")
abstract class NavigationFragmentProbe {
    @Inject(method = "fragment", at = @At("HEAD"))
    private void veiled$countBytes(NavigationPieceFragmentPayload payload, CallbackInfo callback) {
        NavigationBaselineProbe.fragments++;
        NavigationBaselineProbe.fragmentBytes += payload.bytes().length;
    }
}
