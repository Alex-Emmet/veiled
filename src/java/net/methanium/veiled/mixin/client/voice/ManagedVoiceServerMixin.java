package net.methanium.veiled.mixin.client.voice;

import net.minecraft.server.MinecraftServer;
import net.methanium.veiled.server.hosting.HostedServerContexts;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(targets = "de.maxhenkel.voicechat.intercompatibility.ClientCrossSideManager", remap = false)
public abstract class ManagedVoiceServerMixin {
    @Inject(method = "shouldRunVoiceChatServer", at = @At("HEAD"), cancellable = true, remap = false)
    private void managedVoiceServer(MinecraftServer server, CallbackInfoReturnable<Boolean> result) {
        if (HostedServerContexts.get(server) != null) result.setReturnValue(true);
    }
}
