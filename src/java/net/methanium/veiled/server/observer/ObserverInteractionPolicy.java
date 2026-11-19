package net.methanium.veiled.server.observer;

import net.methanium.veiled.server.runtime.*;

import net.methanium.veiled.server.*;

import net.minecraft.world.entity.Entity;
import net.minecraft.server.level.ServerPlayer;

public final class ObserverInteractionPolicy {
    private ObserverInteractionPolicy() {}

    public static boolean ordinary(Entity entity) {
        if (!(entity instanceof ServerPlayer player)) return false;
        var manager = ServerRuntime.find(player.level().getServer());
        return manager != null && (manager.observers().ordinaryObserver(player.getUUID()) || manager.observerLifecycle().pendingEvacuation(player.getUUID()));
    }

    public static boolean mayInteract(ServerPlayer player, GameManager manager) {
        if (manager.privateWaitingRestricted(player)) return false;
        if (manager.observerLifecycle().pendingEvacuation(player.getUUID())) return false;
        if (manager.observers().ordinaryObserver(player.getUUID())) return false;
        return !manager.observers().adminObserver(player.getUUID()) || administrator(player, manager);
    }

    public static boolean administrator(ServerPlayer player, GameManager manager) {
        return manager.isActiveMatchLevel(player.level()) && manager.observers().adminObserver(player.getUUID())
            && VeiledPermissions.canAdminister(player.createCommandSourceStack());
    }
}
