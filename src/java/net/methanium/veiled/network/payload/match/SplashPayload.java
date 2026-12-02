package net.methanium.veiled.network.payload.match;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.methanium.veiled.network.notice.UiNoticePriority;

public record SplashPayload(String titleKey, String subtitleKey, String argument, long durationTicks,
        UiNoticePriority priority, String group, String key, java.util.UUID matchId,
        net.methanium.veiled.game.session.state.MatchPhase originPhase)
        implements CustomPacketPayload {
    public static final Type<SplashPayload> TYPE = new Type<>(Veiled.id("splash"));
    public static final StreamCodec<RegistryFriendlyByteBuf, SplashPayload> CODEC = StreamCodec.of((buffer, payload) -> {
        buffer.writeUtf(payload.titleKey());
        buffer.writeUtf(payload.subtitleKey());
        buffer.writeUtf(payload.argument());
        buffer.writeVarLong(payload.durationTicks());
        buffer.writeUtf(payload.priority().name());
        buffer.writeUtf(payload.group());
        buffer.writeUtf(payload.key());
        buffer.writeUUID(payload.matchId());
        buffer.writeEnum(payload.originPhase());
    }, buffer -> new SplashPayload(buffer.readUtf(), buffer.readUtf(), buffer.readUtf(), buffer.readVarLong(),
        UiNoticePriority.valueOf(buffer.readUtf()), buffer.readUtf(), buffer.readUtf(), buffer.readUUID(),
        buffer.readEnum(net.methanium.veiled.game.session.state.MatchPhase.class)));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
