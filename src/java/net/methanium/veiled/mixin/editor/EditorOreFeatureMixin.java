package net.methanium.veiled.mixin.editor;

import net.methanium.veiled.map.runtime.EditorWorldMutationTracker;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.levelgen.feature.OreFeature;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(OreFeature.class)
abstract class EditorOreFeatureMixin {
    // Ore placement writes chunk sections directly when invoked against a live world.
    @Inject(method = "doPlace", at = @At("RETURN"))
    private void veiled$observeBulkOrePlacement(WorldGenLevel level, RandomSource random, double ax, double bx,
            double az, double bz, double ay, double by, int originX, int originY, int originZ, int width, int height,
            CallbackInfoReturnable<Boolean> result) {
        if (result.getReturnValueZ() && level instanceof ServerLevel serverLevel) EditorWorldMutationTracker.changed(serverLevel);
    }
}
