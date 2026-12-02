package net.methanium.veiled.gametest.mixin;

import net.methanium.veiled.server.presentation.ChatBroadcastProbe;
import net.minecraft.network.chat.ChatType;
import net.minecraft.network.chat.OutgoingChatMessage;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerPlayer.class)
abstract class ChatDeliveryProbe {
    @Inject(method = "sendChatMessage", at = @At("HEAD"))
    private void veiledGametest$captureDelivery(OutgoingChatMessage message, boolean filtered, ChatType.Bound type, CallbackInfo ci) {
        ChatBroadcastProbe.delivered((ServerPlayer) (Object) this, message);
    }
}
