package net.methanium.veiled.network.codec.gameplay;

import net.methanium.veiled.game.knowledge.information.delivery.*;
import net.methanium.veiled.game.knowledge.information.grimoire.*;
import net.methanium.veiled.game.knowledge.information.value.*;

import static net.methanium.veiled.network.codec.common.BoundedCodecPrimitives.*;

import java.util.List;
import java.util.function.Function;

import net.methanium.veiled.network.codec.common.BoundedCodecPrimitives;
import net.methanium.veiled.network.codec.gameplay.InformationSubjectCodec;
import net.methanium.veiled.game.knowledge.information.grimoire.GrimoireEntry;
import net.methanium.veiled.game.knowledge.information.grimoire.GrimoireMark;
import net.methanium.veiled.game.knowledge.information.grimoire.GrimoireMarkType;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.knowledge.information.value.InformationValueType;
import net.methanium.veiled.game.knowledge.information.value.PlayerRoleValue;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;

public final class InformationValueCodec {
    private InformationValueCodec() {}

    public static final StreamCodec<RegistryFriendlyByteBuf, InformationValue> CODEC =
        StreamCodec.of(InformationValueCodec::write, buffer -> read(buffer, true));

    private static <T> List<T> list(RegistryFriendlyByteBuf buffer, Function<RegistryFriendlyByteBuf, T> reader) {
        return readList(buffer, reader, "Invalid information list size: ");
    }

    private static void write(RegistryFriendlyByteBuf buffer, InformationValue value) {
        buffer.writeEnum(value.type());
        switch (value.type()) {
            case BOOLEAN -> buffer.writeBoolean(value.booleanValue());
            case INTEGER -> buffer.writeVarInt(value.integerValue());
            case TEXT -> string(buffer, value.textValue());
            case ROLE, TEAM, ARCHETYPE -> string(buffer, value.roleId());
            case PLAYER -> uuid(buffer, value.player());
            case PLAYERS -> BoundedCodecPrimitives.list(buffer, value.players(), BoundedCodecPrimitives::uuid);
            case ROLES -> BoundedCodecPrimitives.list(buffer, value.roleIds(), BoundedCodecPrimitives::string);
            case PLAYER_ROLE_PAIRS -> BoundedCodecPrimitives.list(buffer, value.playerRoles(), (out, pair) -> {
                uuid(out, pair.player());
                string(out, pair.roleId());
            });
            case CANDIDATE_ROLE -> {
                buffer.writeBoolean(value.candidateRole().noMatchingRegistration());
                if (!value.candidateRole().noMatchingRegistration()) {
                    BoundedCodecPrimitives.list(buffer, value.candidateRole().players(), BoundedCodecPrimitives::uuid);
                    string(buffer, value.candidateRole().roleId());
                }
            }
            case GRIMOIRE -> BoundedCodecPrimitives.list(buffer, value.grimoire(), (out, entry) -> {
                uuid(out, entry.player());
                string(out, entry.roleId());
                string(out, entry.team());
                string(out, entry.archetype());
                out.writeBoolean(entry.alive());
                BoundedCodecPrimitives.list(out, entry.marks(), (markBuffer, mark) -> {
                    markBuffer.writeEnum(mark.type());
                    optional(markBuffer, mark.detailId(), BoundedCodecPrimitives::string);
                });
            });
            case RECEIVED_INFORMATION -> {
                var received = value.receivedInformation();
                if (received == null) throw new IllegalArgumentException("Missing received information payload");
                uuid(buffer, received.recipient());
                buffer.writeEnum(received.originalType());
                InformationSubjectCodec.CODEC.encode(buffer, received.originalSubject());
                if (received.deliveredValue().type() == InformationValueType.RECEIVED_INFORMATION)
                    throw new IllegalArgumentException("Nested received information is not supported");
                CODEC.encode(buffer, received.deliveredValue());
                string(buffer, received.sourceId());
            }
        }
    }

    private static InformationValue read(RegistryFriendlyByteBuf buffer, boolean permitReceivedInformation) {
        var type = buffer.readEnum(InformationValueType.class);
        if (!permitReceivedInformation && type == InformationValueType.RECEIVED_INFORMATION) {
            throw new IllegalArgumentException("Nested received information is not supported");
        }
        return switch (type) {
            case BOOLEAN -> InformationValue.yesNo(buffer.readBoolean());
            case INTEGER -> InformationValue.integer(buffer.readVarInt());
            case TEXT -> InformationValue.text(string(buffer));
            case ROLE -> InformationValue.role(string(buffer));
            case TEAM -> InformationValue.team(string(buffer));
            case ARCHETYPE -> InformationValue.archetype(string(buffer));
            case PLAYER -> InformationValue.player(uuid(buffer));
            case PLAYERS -> InformationValue.players(list(buffer, BoundedCodecPrimitives::uuid));
            case ROLES -> InformationValue.roles(list(buffer, BoundedCodecPrimitives::string));
            case PLAYER_ROLE_PAIRS -> InformationValue.playerRoles(list(buffer,
                input -> new PlayerRoleValue(uuid(input), string(input))));
            case CANDIDATE_ROLE -> buffer.readBoolean() ? InformationValue.candidateNoMatch()
                : InformationValue.candidateRole(list(buffer, BoundedCodecPrimitives::uuid), string(buffer));
            case GRIMOIRE -> InformationValue.grimoire(list(buffer, input -> new GrimoireEntry(
                uuid(input), string(input), string(input), string(input), input.readBoolean(),
                list(input, markBuffer -> new GrimoireMark(markBuffer.readEnum(GrimoireMarkType.class),
                    optional(markBuffer, BoundedCodecPrimitives::string))))));
            case RECEIVED_INFORMATION -> InformationValue.receivedInformation(new net.methanium.veiled.game.knowledge.information.delivery.ReceivedInformationValue(
                uuid(buffer), buffer.readEnum(net.methanium.veiled.game.knowledge.information.delivery.ObservationType.class),
                InformationSubjectCodec.CODEC.decode(buffer), read(buffer, false), string(buffer)));
        };
    }
}
