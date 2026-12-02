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
        long revision, int entityNetworkId, List<Exposure> exposures) implements CustomPacketPayload, LanternSnapshotHeader.Stamped {
    public record Exposure(UUID lanternId, long itemRevision, InteractionHand hand, BlockPos proxyPosition,
            boolean completeProxyGroup) {
        public Exposure {
            if (itemRevision < 0 || completeProxyGroup && proxyPosition == null) {
                throw new IllegalArgumentException("Invalid lantern exposure");
            }
            if (proxyPosition != null) proxyPosition = proxyPosition.immutable();
        }

        private static final StreamCodec<RegistryFriendlyByteBuf, Exposure> CODEC = StreamCodec.of(
            (buffer, exposure) -> {
                buffer.writeUUID(exposure.lanternId());
                buffer.writeVarLong(exposure.itemRevision());
                buffer.writeEnum(exposure.hand());
                buffer.writeBoolean(exposure.proxyPosition() != null);
                if (exposure.proxyPosition() != null) buffer.writeBlockPos(exposure.proxyPosition());
                buffer.writeBoolean(exposure.completeProxyGroup());
            }, buffer -> new Exposure(buffer.readUUID(), buffer.readVarLong(), buffer.readEnum(InteractionHand.class),
                buffer.readBoolean() ? buffer.readBlockPos() : null, buffer.readBoolean()));
    }

    public LocalLanternProxyPayload {
        exposures = List.copyOf(exposures);
        if (contextSequence < 0 || revision < 0 || entityNetworkId < 0 || exposures.size() > 2) {
            throw new IllegalArgumentException("Invalid lantern exposure snapshot");
        }
        if (exposures.size() == 2) {
            var first = exposures.getFirst();
            var second = exposures.getLast();
            if (first.hand() == second.hand() || first.lanternId().equals(second.lanternId())
                    || first.proxyPosition() != null && first.proxyPosition().equals(second.proxyPosition())
                        && first.completeProxyGroup() != second.completeProxyGroup()) {
                throw new IllegalArgumentException("Conflicting lantern exposures");
            }
        }
    }

    public static final Type<LocalLanternProxyPayload> TYPE = new Type<>(Veiled.id("local_lantern_proxy_v2"));
    private static final StreamCodec<RegistryFriendlyByteBuf, List<Exposure>> EXPOSURES =
        Exposure.CODEC.apply(ByteBufCodecs.list(2));
    public static final StreamCodec<RegistryFriendlyByteBuf, LocalLanternProxyPayload> CODEC = StreamCodec.composite(
        LanternSnapshotHeader.CODEC, LanternSnapshotHeader::of,
        ByteBufCodecs.VAR_INT, LocalLanternProxyPayload::entityNetworkId,
        EXPOSURES, LocalLanternProxyPayload::exposures,
        (header, entity, exposures) -> new LocalLanternProxyPayload(header.matchId(), header.contextId(),
            header.contextSequence(), header.dimension(), header.revision(), entity, exposures));

    @Override public Type<LocalLanternProxyPayload> type() { return TYPE; }
}
