package net.methanium.veiled.mixin;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import java.util.function.Predicate;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.voice.VeiledVoiceRouting;
import net.minecraft.network.chat.ChatType;
import net.minecraft.network.chat.OutgoingChatMessage;
import net.minecraft.network.chat.PlayerChatMessage;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(PlayerList.class)
public abstract class ProximityChatMixin {
    @WrapWithCondition(method = "broadcastChatMessage(Lnet/minecraft/network/chat/PlayerChatMessage;Ljava/util/function/Predicate;Lnet/minecraft/server/level/ServerPlayer;Lnet/minecraft/network/chat/ChatType$Bound;)V",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerPlayer;sendChatMessage(Lnet/minecraft/network/chat/OutgoingChatMessage;ZLnet/minecraft/network/chat/ChatType$Bound;)V"))
    private boolean veiled$mayHearChat(ServerPlayer listener, OutgoingChatMessage outgoing, boolean filtered,
            ChatType.Bound chatType, PlayerChatMessage message, Predicate<ServerPlayer> filter,
            ServerPlayer speaker, ChatType.Bound boundChatType) {
        if (speaker == null || speaker == listener || message.signedContent().startsWith("!")) return true;
        var manager = ServerRuntime.find(speaker.level().getServer());
        if (manager == null || manager.session() == null) return true;
        // Use the room-aware hearing rules without replacing vanilla signed chat delivery.
        return speaker.level() == listener.level()
            && VeiledVoiceRouting.snapshot().canHear(speaker.getUUID(), listener.getUUID());
    }
}
