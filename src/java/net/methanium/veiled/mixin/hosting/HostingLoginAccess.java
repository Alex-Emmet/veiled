package net.methanium.veiled.mixin.hosting;

import net.minecraft.network.Connection;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerLoginPacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ServerLoginPacketListenerImpl.class)
public interface HostingLoginAccess {
    @Accessor("connection") Connection veiled$connection();
    @Accessor("server") MinecraftServer veiled$server();
}
