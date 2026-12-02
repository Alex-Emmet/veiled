package net.methanium.veiled.mixin.editor;

import java.util.function.BooleanSupplier;
import net.methanium.veiled.infrastructure.world.runtime.FrozenChunkRetirement;
import net.methanium.veiled.map.runtime.EditorWorldMutationTracker;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.entity.PersistentEntitySectionManager;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerLevel.class)
public abstract class EditorLevelTickMixin implements FrozenChunkRetirement.EntityOwner {
    @Shadow @Final private PersistentEntitySectionManager<Entity> entityManager;

    @Override
    public FrozenChunkRetirement.Entities veiled$entityStorage() {
        return (FrozenChunkRetirement.Entities) entityManager;
    }

    @Inject(method = "addEntity", at = @At("RETURN"))
    private void veiled$trackEntityAddition(Entity entity,
            org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable<Boolean> ci) {
        if (ci.getReturnValueZ() && EditorWorldMutationTracker.tracksEntity(entity))
            EditorWorldMutationTracker.contentChanged((ServerLevel) (Object) this);
    }

    @Inject(method = "tick", at = @At("HEAD"), cancellable = true)
    private void veiled$freezeSnapshot(BooleanSupplier hasTimeLeft, CallbackInfo ci) {
        var level = (ServerLevel) (Object) this;
        if (EditorWorldMutationTracker.protectedForSave(level)) {
            ci.cancel();
        }
    }
}
