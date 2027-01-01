package net.methanium.veiled.mixin.client.hosting;

import java.util.Optional;
import net.methanium.veiled.client.hosting.minecraft.Minecraft263HostingAdapter;
import net.methanium.veiled.server.hosting.HostedServerContexts;
import net.minecraft.client.Minecraft;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.server.*;
import net.minecraft.server.level.progress.LevelLoadListener;
import net.minecraft.server.packs.repository.PackRepository;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.storage.LevelStorageSource.LevelStorageAccess;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(IntegratedServer.class)
public abstract class ManagedIntegratedServerMixin {
    @Shadow private void updatePermissions() {}

    // Publishing runs on the client thread, but the command list it resends checks live match state.
    @Inject(method = "updatePermissions", at = @At("HEAD"), cancellable = true)
    private void veiled$permissionsOnServerThread(CallbackInfo ci) {
        var server = (IntegratedServer) (Object) this;
        if (server.isSameThread()) return;
        ci.cancel();
        server.execute(this::updatePermissions);
    }

    @Inject(method = "<init>", at = @At("RETURN"))
    private void veiled$associate(Thread thread, Minecraft client, LevelStorageAccess access, PackRepository packs,
            WorldStem stem, Optional<GameRules> rules, Services services, LevelLoadListener listener, CallbackInfo ci) {
        Minecraft263HostingAdapter.constructed(access.getLevelId(), (IntegratedServer)(Object)this);
    }

    @Inject(method = "getMaxPlayers", at = @At("HEAD"), cancellable = true)
    private void veiled$managedPlayerLimit(CallbackInfoReturnable<Integer> result) {
        var context = HostedServerContexts.get((IntegratedServer) (Object) this);
        if (context != null) result.setReturnValue(context.admissionLimits().playerSlots());
    }

    @Redirect(method = "publishServer(Lnet/minecraft/server/MinecraftServer$MultiplayerScope;I)Z", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/server/LanServerPinger;start()V"))
    private void veiled$dedicatedDiscovery(net.minecraft.client.server.LanServerPinger pinger) {
        if (HostedServerContexts.get((IntegratedServer)(Object)this) == null) pinger.start();
    }
}
