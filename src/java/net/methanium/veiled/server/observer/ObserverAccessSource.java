package net.methanium.veiled.server.observer;

import net.minecraft.server.level.ServerPlayer;

@FunctionalInterface
public interface ObserverAccessSource {
    ObserverAccessFrame capture(ServerPlayer player);
}
