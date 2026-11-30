package net.methanium.veiled.network.payload.gameplay.spatial;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record NavigationAccessPayload(UUID matchId, long contextSequence, String graphHash, long revision, boolean permitted,
        Set<Integer> blockedPortals, int part, int parts, Set<BlockPos> blockedPositions) implements CustomPacketPayload {
    public static final int POSITIONS_PER_PART = 4096;
    private static final int LEGACY_PORTAL_LIMIT = 65536;

    public NavigationAccessPayload(UUID id, long revision, boolean permitted, Set<Integer> blocked) {
        this(id, 0, "0".repeat(64), revision, permitted, blocked);
    }

    public NavigationAccessPayload(UUID id, long sequence, String hash, long revision, boolean permitted, Set<Integer> blocked) {
        this(id, sequence, hash, revision, permitted, blocked, 0, 0, Set.of());
    }

    public NavigationAccessPayload {
        if (contextSequence < 0 || !graphHash.matches("[0-9a-f]{64}") || revision < 0 || parts < 0 || part < 0)
            throw new IllegalArgumentException("Invalid navigation access overlay");
        if (parts == 0 && (part != 0 || !blockedPositions.isEmpty() || blockedPortals.size() > LEGACY_PORTAL_LIMIT
                || blockedPortals.stream().anyMatch(id -> id < 0 || id >= LEGACY_PORTAL_LIMIT)))
            throw new IllegalArgumentException("Invalid legacy navigation access bounds");
        if (parts > 0 && (part >= parts || !blockedPortals.isEmpty() || blockedPositions.size() > POSITIONS_PER_PART))
            throw new IllegalArgumentException("Invalid paged navigation access bounds");

        blockedPortals = Set.copyOf(blockedPortals);
        blockedPositions = Set.copyOf(blockedPositions);
    }

    public boolean paged() { return parts > 0; }

    public static long encodedPartBound(int positions) {
        return 512L + Long.BYTES * (long) positions;
    }

    public static final Type<NavigationAccessPayload> TYPE = new Type<>(Veiled.id("spatial_navigation_access_v2"));
    public static final StreamCodec<RegistryFriendlyByteBuf, NavigationAccessPayload> CODEC = StreamCodec.of(
        (buf, value) -> {
            NavigationWireSource.write(buf, value.matchId(), value.contextSequence(), value.graphHash());
            buf.writeLong(value.revision());
            buf.writeBoolean(value.permitted());
            buf.writeVarInt(value.parts());
            if (value.paged()) {
                buf.writeVarInt(value.part());
                buf.writeVarInt(value.blockedPositions().size());
                for (var pos : value.blockedPositions()) buf.writeBlockPos(pos);
            } else {
                buf.writeVarInt(value.blockedPortals().size());
                for (int portal : value.blockedPortals()) buf.writeVarInt(portal);
            }
        }, buf -> {
            var source = NavigationWireSource.read(buf);
            long revision = buf.readLong();
            boolean permitted = buf.readBoolean();
            int parts = buf.readVarInt();
            if (parts < 0) throw new IllegalArgumentException("Invalid navigation access part count");
            if (parts == 0) {
                int count = buf.readVarInt();
                if (count < 0 || count > LEGACY_PORTAL_LIMIT) throw new IllegalArgumentException("Invalid portal count");
                var blocked = new HashSet<Integer>();
                for (int i = 0; i < count; i++) blocked.add(buf.readVarInt());
                return new NavigationAccessPayload(source.match(), source.sequence(), source.hash(), revision, permitted, blocked);
            }

            int part = buf.readVarInt();
            int count = buf.readVarInt();
            if (count < 0 || count > POSITIONS_PER_PART) throw new IllegalArgumentException("Invalid portal position count");
            var blocked = new HashSet<BlockPos>();
            for (int i = 0; i < count; i++) blocked.add(buf.readBlockPos());
            return new NavigationAccessPayload(source.match(), source.sequence(), source.hash(), revision, permitted, Set.of(), part, parts, blocked);
        });

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
