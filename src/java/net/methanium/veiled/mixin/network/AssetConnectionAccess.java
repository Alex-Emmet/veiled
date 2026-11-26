package net.methanium.veiled.mixin.network;

import io.netty.channel.Channel;
import net.minecraft.network.Connection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(Connection.class)
public interface AssetConnectionAccess {
    @Accessor("channel")
    Channel veiled$assetChannel();
}
