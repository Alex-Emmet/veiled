package net.methanium.veiled.baseline.mixin;

import net.methanium.veiled.baseline.NavigationBaselineProbe;
import net.methanium.veiled.client.navigation.NavigationGraphReceiver;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationGraphFragmentPayload;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(NavigationGraphReceiver.class)
abstract class NavigationFragmentProbe {
    @Inject(method = "fragment", at = @At("HEAD"))
    private static void veiled$countBytes(NavigationGraphFragmentPayload payload, CallbackInfo callback) {
        NavigationBaselineProbe.fragments++;
        NavigationBaselineProbe.fragmentBytes += payload.bytes().length;
    }
}
