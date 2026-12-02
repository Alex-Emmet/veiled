package net.methanium.veiled.network.payload.observer;

import net.methanium.veiled.game.knowledge.information.value.*;

public record ObserverGrimoirePayload(
        java.util.UUID roomEpoch,
        java.util.UUID observerSessionId,
        java.util.UUID requestId,
        long grimoireRevision,
        net.methanium.veiled.network.view.gameplay.publicview.PublicMatchView publicView,
        net.methanium.veiled.game.knowledge.information.value.InformationValue grimoire)
        implements net.minecraft.network.protocol.common.custom.CustomPacketPayload {

    public static final Type<ObserverGrimoirePayload> TYPE =
        new Type<>(net.methanium.veiled.Veiled.id("observer_grimoire_v2"));

    public ObserverGrimoirePayload {
        java.util.Objects.requireNonNull(roomEpoch);
        java.util.Objects.requireNonNull(observerSessionId);
        java.util.Objects.requireNonNull(requestId);
        java.util.Objects.requireNonNull(publicView);
        if (grimoireRevision < 0 || grimoire == null || grimoire.type()
                != net.methanium.veiled.game.knowledge.information.value.InformationValueType.GRIMOIRE)
            throw new IllegalArgumentException("Invalid observer Grimoire");
    }

    public static final net.minecraft.network.codec.StreamCodec<
            net.minecraft.network.RegistryFriendlyByteBuf,
            ObserverGrimoirePayload> CODEC =
        net.minecraft.network.codec.StreamCodec.of((buffer, value) -> {
            buffer.writeUUID(value.roomEpoch());
            buffer.writeUUID(value.observerSessionId());
            buffer.writeUUID(value.requestId());
            buffer.writeVarLong(value.grimoireRevision());
            net.methanium.veiled.network.codec.gameplay.PlayerGameViewCodec.PUBLIC_CODEC
                .encode(buffer, value.publicView());
            net.methanium.veiled.network.codec.gameplay.InformationValueCodec.CODEC
                .encode(buffer, value.grimoire());
        }, buffer -> new ObserverGrimoirePayload(
            buffer.readUUID(), buffer.readUUID(), buffer.readUUID(),
            buffer.readVarLong(),
            net.methanium.veiled.network.codec.gameplay.PlayerGameViewCodec.PUBLIC_CODEC.decode(buffer),
            net.methanium.veiled.network.codec.gameplay.InformationValueCodec.CODEC.decode(buffer)));

    @Override public Type<ObserverGrimoirePayload> type() { return TYPE; }
}
