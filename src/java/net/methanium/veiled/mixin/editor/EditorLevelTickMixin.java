package net.methanium.veiled.mixin.editor;

import java.util.function.BooleanSupplier;
import net.methanium.veiled.map.runtime.EditorWorldMutationTracker;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerLevel.class)
public abstract class EditorLevelTickMixin {
    @Inject(method = "tick", at = @At("HEAD"), cancellable = true)
    private void veiled$freezeSnapshot(BooleanSupplier hasTimeLeft, CallbackInfo ci) {
        if (EditorWorldMutationTracker.protectedForSave((ServerLevel) (Object) this)) ci.cancel();
    }
}
