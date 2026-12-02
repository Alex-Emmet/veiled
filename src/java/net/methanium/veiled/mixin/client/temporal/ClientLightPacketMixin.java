package net.methanium.veiled.mixin.client.temporal;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.methanium.veiled.client.atmosphere.temporal.ClientLightingChanges.ReactiveRegion;
import net.methanium.veiled.client.atmosphere.temporal.ClientLightingWork;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundLightUpdatePacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ClientPacketListener.class)
abstract class ClientLightPacketMixin {
    @WrapOperation(method = "handleLightUpdatePacket", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/multiplayer/ClientLevel;queueLightUpdate(Ljava/lang/Runnable;)V"))
    private void veiled$scopeBlockLight(ClientLevel level, Runnable update, Operation<Void> original,
            ClientboundLightUpdatePacket packet) {
        var data = packet.lightData();
        if (data.skyYMask().isEmpty() && data.emptySkyYMask().isEmpty()
                && level.hasChunk(packet.x(), packet.z())) {
            var changed = (java.util.BitSet) data.blockYMask().clone();
            changed.or(data.emptyBlockYMask());
            if (!changed.isEmpty()) {
                int base = level.getChunkSource().getLightEngine().getMinLightSection();
                int minY = (base + changed.nextSetBit(0)) * 16;
                int maxY = (base + changed.length()) * 16;
                int x = packet.x() * 16, z = packet.z() * 16;
                var region = new ReactiveRegion(x - 2, minY - 2, z - 2, x + 18, maxY + 2, z + 18);
                if (((ClientLightingWork) level).veiled$enqueueScopedLight(update, region)) return;
            }
        }
        original.call(level, update);
    }
}
