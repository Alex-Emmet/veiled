package net.methanium.veiled.network.payload.setup.map;

import java.util.Objects;
import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;

public record SelectionStamp(UUID scope, long epoch, UUID operation) {
    public SelectionStamp {
        Objects.requireNonNull(scope);
        Objects.requireNonNull(operation);
        if (epoch < 0) throw new IllegalArgumentException("Negative selection ledger epoch");
    }

    static final StreamCodec<RegistryFriendlyByteBuf, SelectionStamp> CODEC = StreamCodec.of((buf, stamp) -> {
        buf.writeUUID(stamp.scope());
        buf.writeVarLong(stamp.epoch());
        buf.writeUUID(stamp.operation());
    }, buf -> new SelectionStamp(buf.readUUID(), buf.readVarLong(), buf.readUUID()));
}
