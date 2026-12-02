package net.methanium.veiled.server.observer;

import net.methanium.veiled.server.*;

import java.util.function.Supplier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/** Authorization is scoped to the synchronous vanilla world operation, including neighbor writes. */
public final class ObserverMaintenancePolicy {
    private static final ThreadLocal<ServerPlayer> actor = new ThreadLocal<>();
    private ObserverMaintenancePolicy() {}

    public static <T> T perform(ServerPlayer player, Supplier<T> operation) {
        var manager = ServerRuntime.find(player.level().getServer());
        if (manager == null || !ObserverInteractionPolicy.administrator(player, manager)) return operation.get();
        var previous = actor.get();
        actor.set(player);
        try { return operation.get(); }
        finally { if (previous == null) actor.remove(); else actor.set(previous); }
    }

    public static ServerPlayer authorizedActor(ServerLevel level) {
        var player = actor.get();
        if (player == null || player.level() != level) return null;
        var manager = ServerRuntime.find(level.getServer());
        return manager != null && ObserverInteractionPolicy.administrator(player, manager) ? player : null;
    }
}
