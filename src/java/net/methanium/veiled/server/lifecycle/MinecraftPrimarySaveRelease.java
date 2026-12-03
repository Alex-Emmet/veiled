package net.methanium.veiled.server.lifecycle;

import java.io.IOException;
import java.util.function.BooleanSupplier;
import net.methanium.veiled.mixin.persistence.DirectoryFileLockAccess;
import net.methanium.veiled.mixin.persistence.LevelStorageLockAccess;
import net.minecraft.world.level.storage.LevelStorageSource.LevelStorageAccess;

final class MinecraftPrimarySaveRelease implements PrimarySaveRelease.Adapter {
    @FunctionalInterface
    interface IoStep { void run() throws IOException; }

    private final BooleanSupplier ownsOpenChannel;
    private final BooleanSupplier lockValid;
    private final IoStep unlock;
    private final IoStep closeChannel;
    private boolean unlocked;

    static MinecraftPrimarySaveRelease forStorage(LevelStorageAccess storage) {
        var access = (LevelStorageLockAccess) storage;
        var directory = access.veiled$directoryLock();
        var lock = ((DirectoryFileLockAccess) directory).veiled$fileLock();
        var channel = lock.channel();
        return new MinecraftPrimarySaveRelease(
            () -> access.veiled$directoryLock() == directory && channel.isOpen(),
            lock::isValid, lock::release, channel::close);
    }

    MinecraftPrimarySaveRelease(BooleanSupplier ownsOpenChannel, BooleanSupplier lockValid, IoStep unlock, IoStep closeChannel) {
        this.ownsOpenChannel = ownsOpenChannel;
        this.lockValid = lockValid;
        this.unlock = unlock;
        this.closeChannel = closeChannel;
    }

    @Override public String stage() {
        return unlocked ? "close lock channel" : "release file lock";
    }

    @Override public PrimarySaveRelease.Outcome tryRelease() {
        if (!ownsOpenChannel.getAsBoolean()) {
            return new PrimarySaveRelease.Uncertain(new IOException("Primary save lock channel is no longer owned and open"));
        }
        if (!unlocked) {
            try {
                if (lockValid.getAsBoolean()) unlock.run();
                unlocked = !lockValid.getAsBoolean();
                if (!unlocked) return new PrimarySaveRelease.Uncertain(new IOException("Primary save file lock is still valid"));
            } catch (IOException failure) {
                // A failed unlock may still invalidate the lock. Resume only with the original open channel.
                return ownsOpenChannel.getAsBoolean()
                    ? new PrimarySaveRelease.Retryable(failure) : new PrimarySaveRelease.Uncertain(failure);
            }
        }
        try {
            // A channel can report closed even when its native close threw.
            closeChannel.run();
            return new PrimarySaveRelease.Released();
        } catch (IOException failure) {
            return new PrimarySaveRelease.Uncertain(failure);
        }
    }
}
