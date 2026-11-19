package net.methanium.veiled.mixin.editor;

import net.methanium.veiled.map.runtime.EditorWorldMutationTracker;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(BlockEntity.class)
public abstract class EditorBlockEntityMixin {
    @Inject(method = "setChanged()V", at = @At("RETURN"))
    private void veiled$trackPersistentData(CallbackInfo ci) {
        var entity = (BlockEntity) (Object) this;
        if (entity.getLevel() instanceof ServerLevel level) EditorWorldMutationTracker.changed(level, entity.getBlockPos());
    }
}
