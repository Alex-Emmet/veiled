package net.methanium.veiled.mixin.client.reflection;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import net.methanium.veiled.client.atmosphere.reflection.ReflectionControlAtlas;
import net.minecraft.client.renderer.texture.SpriteLoader;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.metadata.MetadataSectionType;
import net.minecraft.server.packs.resources.ResourceManager;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

@Mixin(SpriteLoader.class)
@SuppressWarnings("deprecation")
abstract class ReflectionSpriteLoaderMixin {
    @Shadow @Final private Identifier location;

    @WrapMethod(method = "loadAndStitch")
    private CompletableFuture<SpriteLoader.Preparations> veiled$prepareControlSprites(ResourceManager manager,
            Identifier atlasResources, int maxMip, Executor executor, Set<MetadataSectionType<?>> metadata,
            Operation<CompletableFuture<SpriteLoader.Preparations>> original) {
        var loaded = original.call(manager, atlasResources, maxMip, executor, metadata);
        if (!TextureAtlas.LOCATION_BLOCKS.equals(location)) return loaded;

        return loaded.thenCompose(atlas -> atlas.readyForUpload().thenApplyAsync(ignored -> {
            ReflectionControlAtlas.prepare(atlas, manager);
            return atlas;
        }, executor));
    }
}
