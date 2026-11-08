package net.methanium.veiled.network.payload.spatial;

import java.util.*;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record TutorialNoticePayload(UUID contextId, long contextSequence, UUID runId, long runRevision,
        String objectiveId, long objectiveRevision, UUID eventId, String titleKey, String textKey,
        List<String> arguments, String soundId, int lifetimeTicks, boolean clear) implements CustomPacketPayload {
    public TutorialNoticePayload {
        Objects.requireNonNull(contextId); Objects.requireNonNull(runId); Objects.requireNonNull(eventId);
        arguments = List.copyOf(arguments);
        if (contextSequence < 0 || runRevision < 0 || objectiveRevision < 0 || objectiveId.isBlank() || objectiveId.length() > 80
                || titleKey.length() > 256 || textKey.length() > 256 || soundId.length() > 256
                || arguments.size() > 16 || arguments.stream().anyMatch(value -> value.length() > 256)
                || !clear && (titleKey.isBlank() || textKey.isBlank() || lifetimeTicks < 1 || lifetimeTicks > 12000))
            throw new IllegalArgumentException("Invalid tutorial notice");
    }
    public static final Type<TutorialNoticePayload> TYPE = new Type<>(net.methanium.veiled.Veiled.id("tutorial_notice_v1"));
    public static final StreamCodec<RegistryFriendlyByteBuf, TutorialNoticePayload> CODEC = StreamCodec.of(
        (buf, value) -> {
            buf.writeUUID(value.contextId()); buf.writeVarLong(value.contextSequence()); buf.writeUUID(value.runId()); buf.writeVarLong(value.runRevision());
            buf.writeUtf(value.objectiveId(), 80); buf.writeVarLong(value.objectiveRevision()); buf.writeUUID(value.eventId());
            buf.writeUtf(value.titleKey(), 256); buf.writeUtf(value.textKey(), 256); buf.writeVarInt(value.arguments().size());
            for (var argument : value.arguments()) buf.writeUtf(argument, 256);
            buf.writeUtf(value.soundId(), 256); buf.writeVarInt(value.lifetimeTicks()); buf.writeBoolean(value.clear());
        }, buf -> {
            var context = buf.readUUID(); long sequence = buf.readVarLong(); var run = buf.readUUID(); long runRevision = buf.readVarLong();
            String objective = buf.readUtf(80); long revision = buf.readVarLong(); var event = buf.readUUID();
            String title = buf.readUtf(256), text = buf.readUtf(256); int count = buf.readVarInt();
            if (count < 0 || count > 16) throw new IllegalArgumentException("Too many tutorial arguments");
            var arguments = new ArrayList<String>(); for (int i = 0; i < count; i++) arguments.add(buf.readUtf(256));
            return new TutorialNoticePayload(context, sequence, run, runRevision, objective, revision, event, title, text,
                arguments, buf.readUtf(256), buf.readVarInt(), buf.readBoolean());
        });
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
