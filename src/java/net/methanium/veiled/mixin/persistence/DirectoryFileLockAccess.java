package net.methanium.veiled.mixin.persistence;

import java.nio.channels.FileLock;
import net.minecraft.util.DirectoryLock;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(DirectoryLock.class)
public interface DirectoryFileLockAccess {
    @Accessor("lock")
    FileLock veiled$fileLock();
}
