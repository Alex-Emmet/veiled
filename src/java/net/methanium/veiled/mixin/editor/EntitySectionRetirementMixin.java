package net.methanium.veiled.mixin.editor;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.Queue;
import net.methanium.veiled.infrastructure.world.WorldWorkBudget;
import net.methanium.veiled.infrastructure.world.runtime.FrozenChunkRetirement;
import net.minecraft.world.level.entity.PersistentEntitySectionManager;
import net.minecraft.world.level.entity.Visibility;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.gen.Invoker;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(PersistentEntitySectionManager.class)
abstract class EntitySectionRetirementMixin implements FrozenChunkRetirement.Entities {
    @Shadow @Final private Long2ObjectMap<Visibility> chunkVisibility;
    @Shadow @Final private LongSet chunksToUnload;
    @Shadow public abstract void processPendingLoads();
    @Unique private WorldWorkBudget veiled$loadBudget;

    @Invoker("processChunkUnload")
    abstract boolean veiled$unloadEntities(long chunk);

    @Override
    public void veiled$advanceLoads(WorldWorkBudget budget) {
        veiled$loadBudget = budget;
        try {
            processPendingLoads();
        } finally {
            veiled$loadBudget = null;
        }
    }

    @WrapOperation(method = "processPendingLoads", at = @At(value = "INVOKE", target = "Ljava/util/Queue;poll()Ljava/lang/Object;"))
    private Object veiled$pollLoad(Queue<?> inbox, Operation<Object> original) {
        if (veiled$loadBudget != null && (inbox.isEmpty() || !veiled$loadBudget.tryAction())) return null;
        return original.call(inbox);
    }

    @Override
    public boolean veiled$entityColumnSettled(long chunk, WorldWorkBudget budget) {
        if (chunkVisibility.get(chunk) != Visibility.HIDDEN || !chunksToUnload.contains(chunk)) return true;
        if (!budget.tryAction() || !veiled$unloadEntities(chunk)) return false;
        chunksToUnload.remove(chunk);
        return true;
    }
}
