package net.methanium.veiled.network.payload.gameplay;

import java.util.*;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record NavigationAccessPayload(UUID matchId, long contextSequence, String graphHash, long revision, boolean permitted, Set<Integer> blockedPortals) implements CustomPacketPayload {
    public NavigationAccessPayload(UUID id, long revision, boolean permitted, Set<Integer> blocked) { this(id, 0, "0".repeat(64), revision, permitted, blocked); }
    public NavigationAccessPayload {
        blockedPortals = Set.copyOf(blockedPortals);
        if (contextSequence < 0 || !graphHash.matches("[0-9a-f]{64}") || revision < 0 || blockedPortals.size() > 65536 || blockedPortals.stream().anyMatch(id -> id < 0 || id >= 65536))
            throw new IllegalArgumentException("Invalid navigation access overlay");
    }
    public static final Type<NavigationAccessPayload> TYPE = new Type<>(net.methanium.veiled.Veiled.id("spatial_navigation_access_v1"));
    public static final StreamCodec<RegistryFriendlyByteBuf, NavigationAccessPayload> CODEC = StreamCodec.of(
        (buf, value) -> {
            buf.writeUUID(value.matchId()); buf.writeVarLong(value.contextSequence()); buf.writeUtf(value.graphHash(), 64); buf.writeLong(value.revision()); buf.writeBoolean(value.permitted());
            buf.writeVarInt(value.blockedPortals().size()); for (int portal : value.blockedPortals()) buf.writeVarInt(portal);
        }, buf -> {
            var match = buf.readUUID(); long sequence = buf.readVarLong(); String hash = buf.readUtf(64); long revision = buf.readLong(); boolean permitted = buf.readBoolean();
            int count = buf.readVarInt(); if (count < 0 || count > 65536) throw new IllegalArgumentException("Invalid portal count");
            var blocked = new HashSet<Integer>(); for (int i = 0; i < count; i++) blocked.add(buf.readVarInt());
            return new NavigationAccessPayload(match, sequence, hash, revision, permitted, blocked);
        });
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
