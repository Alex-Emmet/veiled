package net.methanium.veiled.network.payload.gameplay.spatial;

import java.util.List;
import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;

public record LocalLanternProxyPayload(UUID matchId, UUID contextId, long contextSequence, Identifier dimension,
        long revision, List<Exposure> exposures) implements CustomPacketPayload {
    public record Exposure(UUID lanternId, long itemRevision, InteractionHand hand, BlockPos proxyPosition) {
        public Exposure {
            if (itemRevision < 0) throw new IllegalArgumentException("Invalid lantern item revision");
            if (proxyPosition != null) proxyPosition = proxyPosition.immutable();
        }

        private static final StreamCodec<RegistryFriendlyByteBuf, Exposure> CODEC = StreamCodec.of(
            (buffer, exposure) -> {
                buffer.writeUUID(exposure.lanternId());
                buffer.writeVarLong(exposure.itemRevision());
                buffer.writeEnum(exposure.hand());
                buffer.writeBoolean(exposure.proxyPosition() != null);
                if (exposure.proxyPosition() != null) buffer.writeBlockPos(exposure.proxyPosition());
            }, buffer -> new Exposure(buffer.readUUID(), buffer.readVarLong(), buffer.readEnum(InteractionHand.class),
                buffer.readBoolean() ? buffer.readBlockPos() : null));
    }

    public LocalLanternProxyPayload {
        exposures = List.copyOf(exposures);
        if (contextSequence < 0 || revision < 0 || exposures.size() > 2
                || exposures.size() == 2 && (exposures.getFirst().hand() == exposures.getLast().hand()
                    || exposures.getFirst().lanternId().equals(exposures.getLast().lanternId()))) {
            throw new IllegalArgumentException("Invalid lantern exposure snapshot");
        }
    }

    public static final Type<LocalLanternProxyPayload> TYPE = new Type<>(Veiled.id("local_lantern_proxy"));
    private static final StreamCodec<RegistryFriendlyByteBuf, List<Exposure>> EXPOSURES =
        Exposure.CODEC.apply(ByteBufCodecs.list(2));
    public static final StreamCodec<RegistryFriendlyByteBuf, LocalLanternProxyPayload> CODEC = StreamCodec.of(
        (buffer, payload) -> {
            buffer.writeUUID(payload.matchId());
            buffer.writeUUID(payload.contextId());
            buffer.writeVarLong(payload.contextSequence());
            buffer.writeIdentifier(payload.dimension());
            buffer.writeVarLong(payload.revision());
            EXPOSURES.encode(buffer, payload.exposures());
        }, buffer -> new LocalLanternProxyPayload(buffer.readUUID(), buffer.readUUID(), buffer.readVarLong(),
            buffer.readIdentifier(), buffer.readVarLong(), EXPOSURES.decode(buffer)));

    @Override public Type<LocalLanternProxyPayload> type() { return TYPE; }
}
