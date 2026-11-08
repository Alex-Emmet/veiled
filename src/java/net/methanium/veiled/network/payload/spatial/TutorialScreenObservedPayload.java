package net.methanium.veiled.network.payload.spatial;

import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record TutorialScreenObservedPayload(UUID contextId, long contextSequence, UUID runId, String objectiveId,
        long objectiveRevision, String screenId) implements CustomPacketPayload {
    public TutorialScreenObservedPayload {
        if (contextSequence < 0 || objectiveRevision < 0 || objectiveId.isBlank() || objectiveId.length() > 80
                || screenId.isBlank() || screenId.length() > 80) throw new IllegalArgumentException("Invalid tutorial screen acknowledgement");
    }
    public static final Type<TutorialScreenObservedPayload> TYPE = new Type<>(net.methanium.veiled.Veiled.id("tutorial_screen_observed_v1"));
    public static final StreamCodec<RegistryFriendlyByteBuf, TutorialScreenObservedPayload> CODEC = StreamCodec.of(
        (buf, value) -> { buf.writeUUID(value.contextId()); buf.writeVarLong(value.contextSequence()); buf.writeUUID(value.runId());
            buf.writeUtf(value.objectiveId(), 80); buf.writeVarLong(value.objectiveRevision()); buf.writeUtf(value.screenId(), 80); },
        buf -> new TutorialScreenObservedPayload(buf.readUUID(), buf.readVarLong(), buf.readUUID(), buf.readUtf(80), buf.readVarLong(), buf.readUtf(80)));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
