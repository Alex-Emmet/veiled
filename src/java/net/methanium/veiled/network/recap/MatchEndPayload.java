package net.methanium.veiled.network.recap;

import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.presentation.recap.ending.MatchEndPlan;
import net.methanium.veiled.presentation.recap.model.PersonalResult;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record MatchEndPayload(UUID room, UUID match, UUID admission, long elapsedTicks,
        long titleOffset, long firstEntryOffset, long entryGapTicks, long durationTicks,
        int entryCount, boolean complete, String contentHash, PersonalResult personal, Team winningTeam,
        Purpose purpose) implements CustomPacketPayload {
    public enum Purpose { LIVE, RESUME }
    public static final Type<MatchEndPayload> TYPE = new Type<>(Veiled.id("match_end_v2"));
    public MatchEndPayload {
        Objects.requireNonNull(room);
        Objects.requireNonNull(match);
        Objects.requireNonNull(personal);
        Objects.requireNonNull(winningTeam);
        Objects.requireNonNull(purpose);
        if (elapsedTicks < 0 || titleOffset < 0 || firstEntryOffset < titleOffset || entryGapTicks < 0
                || durationTicks < firstEntryOffset || entryCount < 0 || entryCount > MatchEndPlan.MAX_ENTRIES
                || contentHash == null || !contentHash.matches("[0-9a-f]{64}"))
            throw new IllegalArgumentException("Invalid match-end sample");
        long last = entryCount == 0 ? titleOffset : Math.addExact(firstEntryOffset, Math.multiplyExact(entryCount - 1L, entryGapTicks));
        if (last > durationTicks) throw new IllegalArgumentException("Result reveal exceeds its duration");
    }
    public static final StreamCodec<RegistryFriendlyByteBuf, MatchEndPayload> CODEC = StreamCodec.of((buf, value) -> {
        buf.writeUUID(value.room);
        buf.writeUUID(value.match);
        buf.writeBoolean(value.admission != null);
        if (value.admission != null) buf.writeUUID(value.admission);
        buf.writeVarLong(value.elapsedTicks);
        buf.writeVarLong(value.titleOffset);
        buf.writeVarLong(value.firstEntryOffset);
        buf.writeVarLong(value.entryGapTicks);
        buf.writeVarLong(value.durationTicks);
        buf.writeVarInt(value.entryCount);
        buf.writeBoolean(value.complete);
        buf.writeUtf(value.contentHash, 64);
        buf.writeEnum(value.personal);
        buf.writeEnum(value.winningTeam);
        buf.writeEnum(value.purpose);
    }, buf -> new MatchEndPayload(buf.readUUID(), buf.readUUID(), buf.readBoolean() ? buf.readUUID() : null,
        buf.readVarLong(), buf.readVarLong(), buf.readVarLong(), buf.readVarLong(), buf.readVarLong(), buf.readVarInt(),
        buf.readBoolean(), buf.readUtf(64), buf.readEnum(PersonalResult.class), buf.readEnum(Team.class), buf.readEnum(Purpose.class)));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
