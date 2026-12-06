package net.methanium.veiled.mixin.atmosphere;

import net.methanium.veiled.server.presentation.PublishedOpticalHints;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.network.PlayerChunkSender;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(PlayerChunkSender.class)
abstract class PlayerOpticalChunkSenderMixin {
    @Inject(method = "sendChunk", at = @At("RETURN"))
    private static void veiled$sendOpticalHints(ServerGamePacketListenerImpl connection, ServerLevel level, LevelChunk chunk,
            CallbackInfo callback) {
        PublishedOpticalHints.sendChunk(connection.player, level, chunk);
    }
}
