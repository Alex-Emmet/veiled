package net.methanium.veiled.network.payload.setup.roster;

import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record RolePoolOperationPayload(RolePoolOperation operation) implements CustomPacketPayload {
    public static final Type<RolePoolOperationPayload> TYPE = new Type<>(Veiled.id("role_pool_operation"));
    public static final StreamCodec<RegistryFriendlyByteBuf, RolePoolOperationPayload> CODEC = StreamCodec.composite(
        ByteBufCodecs.idMapper(index -> RolePoolOperation.values()[index], RolePoolOperation::ordinal),
        RolePoolOperationPayload::operation, RolePoolOperationPayload::new);

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
