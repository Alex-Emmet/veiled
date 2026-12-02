package net.methanium.veiled.mixin.persistence;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import net.methanium.veiled.server.hosting.HostedServerContexts;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.dimension.LevelStem;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(MinecraftServer.class)
public abstract class OverworldStartupMixin {
    @ModifyExpressionValue(method = "createLevels", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/core/Registry;entrySet()Ljava/util/Set;"))
    private Set<Map.Entry<ResourceKey<LevelStem>, LevelStem>> veiled$startupDimensions(
            Set<Map.Entry<ResourceKey<LevelStem>, LevelStem>> dimensions) {
        MinecraftServer server = (MinecraftServer) (Object) this;
        if (!server.isDedicatedServer() && HostedServerContexts.get(server) == null) return dimensions;
        return dimensions.stream().filter(entry -> entry.getKey().equals(LevelStem.OVERWORLD)).collect(Collectors.toSet());
    }
}
