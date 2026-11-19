package net.methanium.veiled.infrastructure.world.runtime;

import net.minecraft.server.MinecraftServer;

final class RuntimeServerThread {
    private RuntimeServerThread() {}

    static void require(MinecraftServer server) {
        if (!server.isSameThread()) throw new IllegalStateException("World lifecycle must run on the server thread");
    }
}
