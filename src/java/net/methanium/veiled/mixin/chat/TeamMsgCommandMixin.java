package net.methanium.veiled.mixin.chat;

import net.methanium.veiled.server.presentation.*;

import java.util.List;
import net.methanium.veiled.server.presentation.PrivateMessagePolicy;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.PlayerChatMessage;
import net.minecraft.server.commands.TeamMsgCommand;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.scores.PlayerTeam;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(TeamMsgCommand.class)
public abstract class TeamMsgCommandMixin {
    @Inject(method = "sendMessage", at = @At("HEAD"), cancellable = true)
    private static void veiled$checkPrivateMessage(CommandSourceStack source, Entity entity, PlayerTeam team,
            List<ServerPlayer> receivers, PlayerChatMessage message, CallbackInfo ci) {
        if (PrivateMessagePolicy.allowed(source, receivers)) return;
        source.sendFailure(Component.translatable("error.veiled.chat.admin_only"));
        ci.cancel();
    }
}
