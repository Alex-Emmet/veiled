package net.methanium.veiled.server.runtime;

import java.util.concurrent.Executor;
import net.minecraft.server.MinecraftServer;

public final class ServerThreadExecutor {
    private ServerThreadExecutor() {}

    public static Executor duringShutdown(MinecraftServer server) {
        return task -> {
            if (server.isSameThread()) {
                server.execute(task);
            } else {
                // MinecraftServer.execute runs tasks inline after it marks the server stopped.
                server.schedule(server.wrapRunnable(task));
            }
        };
    }
}
