package net.methanium.veiled.network.payload.gameplay.spatial;

import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.item.LanternObservation;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;

public record LanternEmitterPayload(UUID matchId, UUID contextId, long contextSequence, Identifier dimension,
        long revision, List<Emitter> emitters, List<Group> groups) implements CustomPacketPayload, LanternSnapshotHeader.Stamped {
    public static final int CAPACITY = 16;
    public static final int LANTERN = 0;

    public record Anchor(UUID entityUuid, int entityNetworkId, InteractionHand hand) {
        public Anchor {
            if (entityNetworkId < 0) throw new IllegalArgumentException("Invalid lantern entity");
        }
    }

    public sealed interface Receipt permits SelfItem, ObservedItem {}
    public record SelfItem(UUID itemId, long itemRevision) implements Receipt {
        public SelfItem {
            if (itemRevision < 0) throw new IllegalArgumentException("Invalid lantern item revision");
        }
    }
    public record ObservedItem(LanternObservation stamp) implements Receipt {}

    public record Emitter(UUID handle, long exposureRevision, Anchor anchor, Receipt receipt, int definition) {
        public Emitter {
            if (exposureRevision < 0 || definition != LANTERN || receipt instanceof SelfItem && anchor.hand() == null) {
                throw new IllegalArgumentException("Invalid lantern emitter");
            }
        }
    }

    public record Group(UUID handle, long revision, BlockPos proxy, List<UUID> members) {
        public Group {
            proxy = proxy.immutable();
            members = List.copyOf(members);
            if (revision < 0 || members.isEmpty() || members.size() > CAPACITY) {
                throw new IllegalArgumentException("Invalid lantern proxy group");
            }
        }
    }

    public LanternEmitterPayload {
        emitters = List.copyOf(emitters);
        groups = List.copyOf(groups);
        if (contextSequence < 0 || revision < 0 || emitters.size() > CAPACITY || groups.size() > CAPACITY) {
            throw new IllegalArgumentException("Invalid lantern snapshot");
        }
        var sources = new HashSet<UUID>();
        var anchors = new HashSet<Anchor>();
        for (var emitter : emitters) {
            if (!sources.add(emitter.handle()) || !anchors.add(emitter.anchor())) {
                throw new IllegalArgumentException("Duplicate lantern emitter");
            }
        }
        var handles = new HashSet<UUID>();
        var proxies = new HashSet<BlockPos>();
        var groupedSources = new HashSet<UUID>();
        for (var group : groups) {
            if (!handles.add(group.handle()) || !proxies.add(group.proxy())) {
                throw new IllegalArgumentException("Duplicate lantern proxy group");
            }
            for (var member : group.members()) {
                if (!sources.contains(member) || !groupedSources.add(member)) {
                    throw new IllegalArgumentException("Invalid lantern proxy group member");
                }
            }
        }
    }

    public static final Type<LanternEmitterPayload> TYPE = new Type<>(Veiled.id("lantern_emitters_v1"));

    private static final StreamCodec<RegistryFriendlyByteBuf, List<Emitter>> EMITTERS =
        StreamCodec.<RegistryFriendlyByteBuf, Emitter>of((buffer, emitter) -> {
            buffer.writeUUID(emitter.handle());
            buffer.writeVarLong(emitter.exposureRevision());
            var anchor = emitter.anchor();
            buffer.writeUUID(anchor.entityUuid());
            buffer.writeVarInt(anchor.entityNetworkId());
            buffer.writeBoolean(anchor.hand() != null);
            if (anchor.hand() != null) buffer.writeEnum(anchor.hand());
            switch (emitter.receipt()) {
                case SelfItem item -> {
                    buffer.writeBoolean(true);
                    buffer.writeUUID(item.itemId());
                    buffer.writeVarLong(item.itemRevision());
                }
                case ObservedItem item -> {
                    buffer.writeBoolean(false);
                    LanternObservation.CODEC.encode(buffer, item.stamp());
                }
            }
            buffer.writeVarInt(emitter.definition());
        }, buffer -> {
            UUID handle = buffer.readUUID();
            long exposure = buffer.readVarLong();
            var anchor = new Anchor(buffer.readUUID(), buffer.readVarInt(),
                buffer.readBoolean() ? buffer.readEnum(InteractionHand.class) : null);
            Receipt receipt = buffer.readBoolean() ? new SelfItem(buffer.readUUID(), buffer.readVarLong())
                : new ObservedItem(LanternObservation.CODEC.decode(buffer));
            return new Emitter(handle, exposure, anchor, receipt, buffer.readVarInt());
        }).apply(ByteBufCodecs.list(CAPACITY));

    private static final StreamCodec<RegistryFriendlyByteBuf, List<UUID>> MEMBERS =
        UUIDUtil.STREAM_CODEC.<RegistryFriendlyByteBuf>cast().apply(ByteBufCodecs.list(CAPACITY));

    private static final StreamCodec<RegistryFriendlyByteBuf, List<Group>> GROUPS =
        StreamCodec.<RegistryFriendlyByteBuf, Group>of((buffer, group) -> {
            buffer.writeUUID(group.handle());
            buffer.writeVarLong(group.revision());
            buffer.writeBlockPos(group.proxy());
            MEMBERS.encode(buffer, group.members());
        }, buffer -> new Group(buffer.readUUID(), buffer.readVarLong(), buffer.readBlockPos(),
            MEMBERS.decode(buffer))).apply(ByteBufCodecs.list(CAPACITY));

    public static final StreamCodec<RegistryFriendlyByteBuf, LanternEmitterPayload> CODEC = StreamCodec.composite(
        LanternSnapshotHeader.CODEC, LanternSnapshotHeader::of,
        EMITTERS, LanternEmitterPayload::emitters,
        GROUPS, LanternEmitterPayload::groups,
        (header, emitters, groups) -> new LanternEmitterPayload(header.matchId(), header.contextId(),
            header.contextSequence(), header.dimension(), header.revision(), emitters, groups));

    @Override public Type<LanternEmitterPayload> type() { return TYPE; }
}
