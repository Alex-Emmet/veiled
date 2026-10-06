package net.methanium.veiled.network.payload;

import java.util.List;
import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record ActionResultPayload(String action, boolean success, String messageKey, List<String> arguments) implements CustomPacketPayload {
    public ActionResultPayload { arguments = List.copyOf(arguments); }
    public static final Type<ActionResultPayload> TYPE = new Type<>(Veiled.id("action_result"));
    public static final StreamCodec<RegistryFriendlyByteBuf, ActionResultPayload> CODEC =
        StreamCodec.composite(
            ByteBufCodecs.STRING_UTF8, ActionResultPayload::action,
            ByteBufCodecs.BOOL, ActionResultPayload::success,
            ByteBufCodecs.STRING_UTF8, ActionResultPayload::messageKey,
            ByteBufCodecs.STRING_UTF8.apply(ByteBufCodecs.list()), ActionResultPayload::arguments,
            ActionResultPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
