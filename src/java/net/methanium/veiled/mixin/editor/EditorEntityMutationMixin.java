package net.methanium.veiled.mixin.editor;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import java.util.Objects;
import net.methanium.veiled.map.runtime.EditorWorldMutationTracker;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.entity.EntityInLevelCallback;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

@Mixin(Entity.class)
abstract class EditorEntityMutationMixin {
    @Shadow private EntityInLevelCallback levelCallback;

    @Unique
    private boolean veiled$isRegisteredEditorEntity(Entity entity) {
        return levelCallback != EntityInLevelCallback.NULL && EditorWorldMutationTracker.tracksEntity(entity);
    }

    @WrapMethod(method = "setCustomName")
    private void veiled$trackName(Component name, Operation<Void> original) {
        var entity = (Entity) (Object) this;
        boolean changed = veiled$isRegisteredEditorEntity(entity) && !Objects.equals(entity.getCustomName(), name);
        original.call(name);
        if (changed) EditorWorldMutationTracker.contentChanged((ServerLevel) entity.level());
    }

    @WrapMethod(method = "setPosRaw")
    private void veiled$trackPosition(double x, double y, double z, Operation<Void> original) {
        var entity = (Entity) (Object) this;
        boolean changed = veiled$isRegisteredEditorEntity(entity)
            && (entity.getX() != x || entity.getY() != y || entity.getZ() != z);
        original.call(x, y, z);
        if (changed) EditorWorldMutationTracker.contentChanged((ServerLevel) entity.level());
    }

    @WrapMethod(method = "setRemoved")
    private void veiled$trackRemoval(Entity.RemovalReason reason, Operation<Void> original) {
        var entity = (Entity) (Object) this;
        var level = entity.level();
        boolean changed = reason != Entity.RemovalReason.UNLOADED_TO_CHUNK
            && veiled$isRegisteredEditorEntity(entity);
        original.call(reason);
        if (changed) EditorWorldMutationTracker.contentChanged((ServerLevel) level);
    }
}
