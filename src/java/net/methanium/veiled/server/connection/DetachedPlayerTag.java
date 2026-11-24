package net.methanium.veiled.server.connection;

import java.io.IOException;
import java.nio.file.Path;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;

public final class DetachedPlayerTag {
    private final UUID playerId;
    private final CompoundTag tag;

    public DetachedPlayerTag(UUID playerId, CompoundTag tag) {
        this.playerId = playerId;
        this.tag = tag.copy();
    }

    public UUID playerId() {
        return playerId;
    }

    public CompoundTag copyForLoad() {
        return tag.copy();
    }

    void writeCompressed(Path target) throws IOException {
        NbtIo.writeCompressed(tag, target);
    }
}
