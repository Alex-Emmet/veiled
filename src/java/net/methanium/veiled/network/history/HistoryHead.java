package net.methanium.veiled.network.history;

import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;

public record HistoryHead(UUID streamId, Kind kind, long revision) {
    public enum Kind { KNOWLEDGE, PUBLIC_ACTIONS, PUBLIC_DECLARATIONS }

    public HistoryHead {
        if (revision < 1) throw new IllegalArgumentException("Invalid history revision");
    }

    public void write(RegistryFriendlyByteBuf buffer) {
        buffer.writeUUID(streamId);
        buffer.writeEnum(kind);
        buffer.writeVarLong(revision);
    }

    public static HistoryHead read(RegistryFriendlyByteBuf buffer) {
        return new HistoryHead(buffer.readUUID(), buffer.readEnum(Kind.class), buffer.readVarLong());
    }
}
