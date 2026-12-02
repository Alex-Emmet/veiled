package net.methanium.veiled.network.payload.match;

import net.methanium.veiled.Veiled;
import net.methanium.veiled.network.view.gameplay.publicview.MatchClockView;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record MatchClockPayload(MatchClockView view) implements CustomPacketPayload {
    public static final Type<MatchClockPayload> TYPE = new Type<>(Veiled.id("match_clock"));
    public static final StreamCodec<RegistryFriendlyByteBuf, MatchClockPayload> CODEC =
        net.methanium.veiled.network.codec.common.MeasuredPayloadCodec.measure(
            net.methanium.veiled.debug.performance.PerformanceCounter.NETWORK_CLOCK_BYTES,
            StreamCodec.of((buffer, payload) -> {
                var view = payload.view();
                buffer.writeUUID(view.matchId());
                buffer.writeVarLong(view.publicRevision());
                buffer.writeLong(view.sampledTick());
                buffer.writeLong(view.ticksRemaining());
                buffer.writeLong(view.meetingRemainingTicks());
            }, buffer -> new MatchClockPayload(new MatchClockView(buffer.readUUID(), buffer.readVarLong(),
                buffer.readLong(), buffer.readLong(), buffer.readLong()))));
    @Override public Type<MatchClockPayload> type() { return TYPE; }
}
