package net.methanium.veiled.server.presentation;

import net.methanium.veiled.server.*;

import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;

@FunctionalInterface
public interface MatchPacketSender {
    void send(ServerPlayer player, CustomPacketPayload payload);
}
