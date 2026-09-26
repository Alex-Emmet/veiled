package net.methanium.veiled.server;

import java.util.ArrayDeque;
import java.util.Objects;
import java.util.Queue;

import net.minecraft.server.MinecraftServer;

public final class ServerNextTickQueue {
    private Queue<Runnable> next = new ArrayDeque<>();

    public void schedule(MinecraftServer server, Runnable task) {
        requireServerThread(server);
        next.add(Objects.requireNonNull(task));
    }

    public void runScheduled(MinecraftServer server) {
        requireServerThread(server);
        Queue<Runnable> ready = next;
        next = new ArrayDeque<>();
        Runnable task;
        while ((task = ready.poll()) != null) {
            try {
                task.run();
            } catch (Throwable failure) {
                net.methanium.veiled.Veiled.LOGGER.error("Failure in next-tick task", failure);
            }
        }
    }

    private static void requireServerThread(MinecraftServer server) {
        if (!server.isSameThread()) {
            throw new IllegalStateException("Operation must run on Minecraft server thread");
        }
    }
}
