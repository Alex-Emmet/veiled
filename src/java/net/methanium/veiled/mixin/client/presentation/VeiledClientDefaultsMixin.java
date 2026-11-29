package net.methanium.veiled.mixin.client.presentation;

import net.methanium.veiled.client.presentation.VeiledClientDefaults;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
public abstract class VeiledClientDefaultsMixin {
    @Inject(method = "<init>", at = @At(value = "FIELD",
        target = "Lnet/minecraft/client/Minecraft;options:Lnet/minecraft/client/Options;",
        opcode = org.objectweb.asm.Opcodes.PUTFIELD, shift = At.Shift.AFTER))
    private void veiled$applyDefaults(CallbackInfo ci) {
        VeiledClientDefaults.applyIfNeeded(((Minecraft) (Object) this).options);
    }
}
