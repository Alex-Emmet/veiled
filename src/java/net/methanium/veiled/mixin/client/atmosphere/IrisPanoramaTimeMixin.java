package net.methanium.veiled.mixin.client.atmosphere;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.methanium.veiled.client.panorama.minecraft.MinecraftPanoramaCapture;
import net.minecraft.client.multiplayer.ClientLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.uniforms.WorldTimeUniforms", remap = false)
abstract class IrisPanoramaTimeMixin {
    @WrapOperation(method = {"getWorldDayTime", "getWorldDay"}, at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/multiplayer/ClientLevel;getDefaultClockTime()J"))
    private static long veiled$freezeWorldClock(ClientLevel level, Operation<Long> original) {
        var atmosphere = MinecraftPanoramaCapture.atmosphere();
        return atmosphere == null ? original.call(level) : atmosphere.clock();
    }
}
