package net.methanium.veiled.network.payload.spatial;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticVoiceMix;
import net.methanium.veiled.spatial.SpatialContextId;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record VoiceMixPayload(UUID room, UUID match, SpatialContextId context, long contextSequence,
        long listenerEpoch, long revision, Map<UUID, Entry> speakers) implements CustomPacketPayload {
    public record Entry(long epoch, AcousticVoiceMix mix, double x, double y, double z) {
        public Entry {
            java.util.Objects.requireNonNull(mix);
            if (epoch < 0 || !Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)
                    || Math.abs(x) > 30_000_000 || Math.abs(y) > 30_000_000 || Math.abs(z) > 30_000_000)
                throw new IllegalArgumentException("Invalid speaker endpoint");
        }
    }
    public static final int MAX_SPEAKERS = 256;
    public static final Type<VoiceMixPayload> TYPE = new Type<>(Veiled.id("voice_mix_v2"));
    public static final StreamCodec<RegistryFriendlyByteBuf, VoiceMixPayload> CODEC = StreamCodec.of(VoiceMixPayload::write, VoiceMixPayload::read);
    public VoiceMixPayload {
        java.util.Objects.requireNonNull(room);
        java.util.Objects.requireNonNull(match);
        java.util.Objects.requireNonNull(context);
        if (contextSequence < 0 || listenerEpoch < 0 || revision < 0 || speakers.size() > MAX_SPEAKERS)
            throw new IllegalArgumentException("Invalid voice mix identity");
        speakers = Map.copyOf(speakers);
    }
    private static void write(RegistryFriendlyByteBuf buffer, VoiceMixPayload value) {
        buffer.writeUUID(value.room());
        buffer.writeUUID(value.match());
        buffer.writeUUID(value.context().value());
        buffer.writeVarLong(value.contextSequence());
        buffer.writeVarLong(value.listenerEpoch());
        buffer.writeVarLong(value.revision());
        buffer.writeVarInt(value.speakers().size());
        value.speakers().forEach((speaker, entry) -> {
            var mix = entry.mix();
            buffer.writeUUID(speaker);
            buffer.writeVarLong(entry.epoch());
            buffer.writeDouble(entry.x());
            buffer.writeDouble(entry.y());
            buffer.writeDouble(entry.z());
            buffer.writeVarInt(mix.sourceCost());
            buffer.writeVarInt(mix.sourceLimit());
            buffer.writeVarInt(mix.targetCost());
            buffer.writeVarInt(mix.clearCost());
            buffer.writeVarInt(mix.outerCost());
            buffer.writeDouble(mix.farLowPassAlpha());
            buffer.writeDouble(mix.progress());
        });
    }
    private static VoiceMixPayload read(RegistryFriendlyByteBuf buffer) {
        UUID room = buffer.readUUID(), match = buffer.readUUID();
        var context = new SpatialContextId(buffer.readUUID());
        long sequence = buffer.readVarLong(), epoch = buffer.readVarLong(), revision = buffer.readVarLong();
        int count = buffer.readVarInt();
        if (count < 0 || count > MAX_SPEAKERS) throw new IllegalArgumentException("Too many voice mix speakers");
        var speakers = new HashMap<UUID, Entry>();
        for (int i = 0; i < count; i++) {
            UUID speaker = buffer.readUUID();
            long speakerEpoch = buffer.readVarLong();
            double x = buffer.readDouble(), y = buffer.readDouble(), z = buffer.readDouble();
            var mix = new AcousticVoiceMix(buffer.readVarInt(), buffer.readVarInt(), buffer.readVarInt(),
                buffer.readVarInt(), buffer.readVarInt(), buffer.readDouble(), buffer.readDouble());
            if (speakers.put(speaker, new Entry(speakerEpoch, mix, x, y, z)) != null)
                throw new IllegalArgumentException("Duplicate voice mix speaker");
        }
        return new VoiceMixPayload(room, match, context, sequence, epoch, revision, speakers);
    }
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
