package net.methanium.veiled.network.recap;

import java.util.Objects;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.presentation.recap.model.PersonalResult;
import net.methanium.veiled.presentation.recap.model.RecapKey;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record RecapAvailablePayload(RecapKey key, int schemaVersion, long revision,
        long completionSequence, RecapDeliveryPurpose purpose, PersonalResult personalResult,
        Team winningTeam, boolean aborted, boolean historyReady) implements CustomPacketPayload {
    public static final Type<RecapAvailablePayload> TYPE = new Type<>(Veiled.id("recap_available_v1"));
    public RecapAvailablePayload {
        Objects.requireNonNull(key); Objects.requireNonNull(purpose);
        Objects.requireNonNull(personalResult); Objects.requireNonNull(winningTeam);
        RecapProtocol.revision(revision);
        if (schemaVersion < 1 || completionSequence < 1) throw new IllegalArgumentException("Invalid recap header");
    }
    public static final StreamCodec<RegistryFriendlyByteBuf, RecapAvailablePayload> CODEC = StreamCodec.of((buf, value) -> {
        buf.writeUUID(value.key.roomEpoch()); buf.writeUUID(value.key.matchId());
        buf.writeVarInt(value.schemaVersion); buf.writeVarLong(value.revision); buf.writeVarLong(value.completionSequence);
        buf.writeEnum(value.purpose); buf.writeEnum(value.personalResult); buf.writeEnum(value.winningTeam);
        buf.writeBoolean(value.aborted); buf.writeBoolean(value.historyReady);
    }, buf -> new RecapAvailablePayload(new RecapKey(buf.readUUID(), buf.readUUID()), buf.readVarInt(),
        buf.readVarLong(), buf.readVarLong(), buf.readEnum(RecapDeliveryPurpose.class), buf.readEnum(PersonalResult.class),
        buf.readEnum(Team.class), buf.readBoolean(), buf.readBoolean()));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
