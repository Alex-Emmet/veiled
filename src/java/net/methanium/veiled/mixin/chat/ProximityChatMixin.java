package net.methanium.veiled.mixin.chat;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import java.util.function.Predicate;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.methanium.veiled.server.chat.ChatAudienceService;
import net.methanium.veiled.server.chat.ChatAudiencePolicy;
import net.minecraft.network.chat.ChatType;
import net.minecraft.network.chat.OutgoingChatMessage;
import net.minecraft.network.chat.PlayerChatMessage;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(PlayerList.class)
public abstract class ProximityChatMixin {
    @WrapMethod(method = "broadcastChatMessage(Lnet/minecraft/network/chat/PlayerChatMessage;Ljava/util/function/Predicate;Lnet/minecraft/server/level/ServerPlayer;Lnet/minecraft/network/chat/ChatType$Bound;)V")
    private void veiled$captureChatAudience(PlayerChatMessage message, Predicate<ServerPlayer> filter,
            ServerPlayer speaker, ChatType.Bound type, Operation<Void> original) {
        var server = ((PlayerList) (Object) this).getServer();
        ChatAudienceService.broadcast(server, () -> original.call(message, filter, speaker, type));
    }

    @WrapWithCondition(method = "broadcastChatMessage(Lnet/minecraft/network/chat/PlayerChatMessage;Ljava/util/function/Predicate;Lnet/minecraft/server/level/ServerPlayer;Lnet/minecraft/network/chat/ChatType$Bound;)V",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerPlayer;sendChatMessage(Lnet/minecraft/network/chat/OutgoingChatMessage;ZLnet/minecraft/network/chat/ChatType$Bound;)V"))
    private boolean veiled$mayHearChat(ServerPlayer listener, OutgoingChatMessage outgoing, boolean filtered,
            ChatType.Bound chatType, PlayerChatMessage message, Predicate<ServerPlayer> filter,
            ServerPlayer speaker, ChatType.Bound boundChatType) {
        if (speaker == null) return true;
        var frame = ChatAudienceService.frameForCurrentBroadcast();
        return ChatAudiencePolicy.mayDeliver(frame.member(speaker), frame.member(listener),
            message.signedContent().startsWith("!"), frame.localAudienceAllows(speaker, listener));
    }
}
