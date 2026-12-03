package net.methanium.veiled.mixin.persistence;

import net.minecraft.util.DirectoryLock;
import net.minecraft.world.level.storage.LevelStorageSource.LevelStorageAccess;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(LevelStorageAccess.class)
public interface LevelStorageLockAccess {
    @Accessor("lock")
    DirectoryLock veiled$directoryLock();
}
