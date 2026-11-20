package net.methanium.veiled.network.codec.gameplay;

import net.methanium.veiled.game.knowledge.information.delivery.ObservationType;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.network.codec.common.BoundedCodecPrimitives;
import net.methanium.veiled.network.view.gameplay.participant.KnowledgeView;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;

public final class KnowledgeViewCodec {
    private KnowledgeViewCodec() {}

    public static final StreamCodec<RegistryFriendlyByteBuf, KnowledgeView> CODEC =
        StreamCodec.of((buffer, value) -> {
            buffer.writeEnum(value.type());
            InformationSubjectCodec.CODEC.encode(buffer, value.subject());
            InformationValueCodec.CODEC.encode(buffer, value.value());
            BoundedCodecPrimitives.string(buffer, value.source());
            buffer.writeVarInt(value.round());
            buffer.writeEnum(value.phase());
        }, buffer -> new KnowledgeView(buffer.readEnum(ObservationType.class), InformationSubjectCodec.CODEC.decode(buffer),
            InformationValueCodec.CODEC.decode(buffer), BoundedCodecPrimitives.string(buffer), buffer.readVarInt(),
            buffer.readEnum(MatchPhase.class)));
}
