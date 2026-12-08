package net.methanium.veiled.network.payload.setup.roster;

import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record SetRosterCountsPayload(int villagers, int burdeners, int accomplices, int instigators, int neutrals)
        implements CustomPacketPayload {
    public static final Type<SetRosterCountsPayload> TYPE = new Type<>(Veiled.id("set_roster_counts"));
    public static final StreamCodec<RegistryFriendlyByteBuf, SetRosterCountsPayload> CODEC = StreamCodec.of(
        SetRosterCountsPayload::write, SetRosterCountsPayload::read);
    private static void write(RegistryFriendlyByteBuf buffer, SetRosterCountsPayload payload) {
        buffer.writeVarInt(payload.villagers()); buffer.writeVarInt(payload.burdeners());
        buffer.writeVarInt(payload.accomplices()); buffer.writeVarInt(payload.instigators());
        buffer.writeVarInt(payload.neutrals());
    }
    private static SetRosterCountsPayload read(RegistryFriendlyByteBuf buffer) {
        return new SetRosterCountsPayload(buffer.readVarInt(), buffer.readVarInt(), buffer.readVarInt(), buffer.readVarInt(), buffer.readVarInt());
    }
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
