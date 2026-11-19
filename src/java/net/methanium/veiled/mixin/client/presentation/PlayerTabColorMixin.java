package net.methanium.veiled.mixin.client.presentation;

import net.methanium.veiled.client.session.*;

import java.util.Comparator;
import java.util.List;
import net.methanium.veiled.client.session.ClientAudienceState;
import net.minecraft.client.gui.components.PlayerTabOverlay;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(PlayerTabOverlay.class)
public abstract class PlayerTabColorMixin {
    @Inject(method = "getNameForDisplay", at = @At("RETURN"), cancellable = true)
    private void veiled$presenceColor(PlayerInfo info, CallbackInfoReturnable<Component> callback) {
        int color = switch (ClientAudienceState.presence(info.getProfile().id())) {
            case LIVING -> 0x80E59B;
            case DEAD -> 0xF18B91;
            case OBSERVER -> 0xBFC3CA;
            case ADMIN_OBSERVER -> 0x83C7F5;
            case LOBBY -> 0xFFFFFF;
        };
        callback.setReturnValue(callback.getReturnValue().copy().withStyle(style -> style.withColor(color)));
    }

    @Inject(method = "getPlayerInfos", at = @At("RETURN"), cancellable = true)
    private void veiled$presenceOrder(CallbackInfoReturnable<List<PlayerInfo>> callback) {
        callback.setReturnValue(callback.getReturnValue().stream().sorted(Comparator
            .comparingInt((PlayerInfo info) -> ClientAudienceState.presence(info.getProfile().id()).ordinal())
            .thenComparing(info -> info.getProfile().name(), String.CASE_INSENSITIVE_ORDER)).toList());
    }
}
