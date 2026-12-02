package net.methanium.veiled.network.payload.match;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record MatchLifecyclePayload(UUID matchId, long revision, MatchClientLifecycle lifecycle)
        implements CustomPacketPayload {
    public static final Type<MatchLifecyclePayload> TYPE = new Type<>(Veiled.id("match_lifecycle"));
    private static final UUID NO_MATCH = new UUID(0, 0);
    public static final StreamCodec<RegistryFriendlyByteBuf, MatchLifecyclePayload> CODEC = StreamCodec.composite(
        ByteBufCodecs.STRING_UTF8.map(UUID::fromString, UUID::toString), MatchLifecyclePayload::matchId,
        ByteBufCodecs.VAR_LONG, MatchLifecyclePayload::revision,
        ByteBufCodecs.VAR_INT.map(value -> MatchClientLifecycle.values()[value], Enum::ordinal),
        MatchLifecyclePayload::lifecycle, MatchLifecyclePayload::new);

    public MatchLifecyclePayload {
        matchId = matchId == null ? NO_MATCH : matchId;
        if (revision < 0) throw new IllegalArgumentException("Lifecycle revision must be nonnegative");
    }

    @Override
    public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
