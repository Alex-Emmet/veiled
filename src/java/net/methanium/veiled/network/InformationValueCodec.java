package net.methanium.veiled.network;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Function;

import net.methanium.veiled.game.information.GrimoireEntry;
import net.methanium.veiled.game.information.GrimoireMark;
import net.methanium.veiled.game.information.GrimoireMarkType;
import net.methanium.veiled.game.information.InformationValue;
import net.methanium.veiled.game.information.InformationValueType;
import net.methanium.veiled.game.information.PlayerRoleValue;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;

public final class InformationValueCodec {
    private InformationValueCodec() {}

    public static final StreamCodec<RegistryFriendlyByteBuf, InformationValue> CODEC =
        StreamCodec.of(InformationValueCodec::write, InformationValueCodec::read);

    private static <T> void list(RegistryFriendlyByteBuf buffer, List<T> values,
            BiConsumer<RegistryFriendlyByteBuf, T> write) {
        buffer.writeVarInt(values.size());
        values.forEach(value -> write.accept(buffer, value));
    }

    private static <T> List<T> list(RegistryFriendlyByteBuf buffer, Function<RegistryFriendlyByteBuf, T> read) {
        int count = buffer.readVarInt();
        if (count < 0 || count > 4096) throw new IllegalArgumentException("Invalid information list size: " + count);
        List<T> values = new ArrayList<>(count);
        for (int index = 0; index < count; index++) values.add(read.apply(buffer));
        return List.copyOf(values);
    }

    private static <T> void optional(RegistryFriendlyByteBuf buffer, T value,
            BiConsumer<RegistryFriendlyByteBuf, T> write) {
        buffer.writeBoolean(value != null);
        if (value != null) write.accept(buffer, value);
    }

    private static <T> T optional(RegistryFriendlyByteBuf buffer, Function<RegistryFriendlyByteBuf, T> read) {
        return buffer.readBoolean() ? read.apply(buffer) : null;
    }

    private static void string(RegistryFriendlyByteBuf buffer, String value) { buffer.writeUtf(value); }
    private static String string(RegistryFriendlyByteBuf buffer) { return buffer.readUtf(); }
    private static void uuid(RegistryFriendlyByteBuf buffer, UUID value) { buffer.writeUUID(value); }
    private static UUID uuid(RegistryFriendlyByteBuf buffer) { return buffer.readUUID(); }

    private static void write(RegistryFriendlyByteBuf buffer, InformationValue value) {
        buffer.writeEnum(value.type());
        switch (value.type()) {
            case BOOLEAN -> buffer.writeBoolean(value.booleanValue());
            case INTEGER -> buffer.writeVarInt(value.integerValue());
            case TEXT -> string(buffer, value.textValue());
            case ROLE, TEAM, ARCHETYPE -> string(buffer, value.roleId());
            case PLAYER -> uuid(buffer, value.player());
            case PLAYERS -> list(buffer, value.players(), InformationValueCodec::uuid);
            case ROLES -> list(buffer, value.roleIds(), InformationValueCodec::string);
            case PLAYER_ROLE_PAIRS -> list(buffer, value.playerRoles(), (out, pair) -> {
                uuid(out, pair.player());
                string(out, pair.roleId());
            });
            case CANDIDATE_ROLE -> {
                buffer.writeBoolean(value.candidateRole().noMatchingRegistration());
                if (!value.candidateRole().noMatchingRegistration()) {
                    list(buffer, value.candidateRole().players(), InformationValueCodec::uuid);
                    string(buffer, value.candidateRole().roleId());
                }
            }
            case GRIMOIRE -> list(buffer, value.grimoire(), (out, entry) -> {
                uuid(out, entry.player());
                string(out, entry.roleId());
                string(out, entry.team());
                string(out, entry.archetype());
                out.writeBoolean(entry.alive());
                list(out, entry.marks(), (markBuffer, mark) -> {
                    markBuffer.writeEnum(mark.type());
                    optional(markBuffer, mark.detailId(), InformationValueCodec::string);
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
                string(buffer, received.sourceAbilityId());
            }
        }
    }

    private static InformationValue read(RegistryFriendlyByteBuf buffer) {
        return switch (buffer.readEnum(InformationValueType.class)) {
            case BOOLEAN -> InformationValue.yesNo(buffer.readBoolean());
            case INTEGER -> InformationValue.integer(buffer.readVarInt());
            case TEXT -> InformationValue.text(string(buffer));
            case ROLE -> InformationValue.role(string(buffer));
            case TEAM -> InformationValue.team(string(buffer));
            case ARCHETYPE -> InformationValue.archetype(string(buffer));
            case PLAYER -> InformationValue.player(uuid(buffer));
            case PLAYERS -> InformationValue.players(list(buffer, InformationValueCodec::uuid));
            case ROLES -> InformationValue.roles(list(buffer, InformationValueCodec::string));
            case PLAYER_ROLE_PAIRS -> InformationValue.playerRoles(list(buffer,
                input -> new PlayerRoleValue(uuid(input), string(input))));
            case CANDIDATE_ROLE -> buffer.readBoolean() ? InformationValue.candidateNoMatch()
                : InformationValue.candidateRole(list(buffer, InformationValueCodec::uuid), string(buffer));
            case GRIMOIRE -> InformationValue.grimoire(list(buffer, input -> new GrimoireEntry(
                uuid(input), string(input), string(input), string(input), input.readBoolean(),
                list(input, markBuffer -> new GrimoireMark(markBuffer.readEnum(GrimoireMarkType.class),
                    optional(markBuffer, InformationValueCodec::string))))));
            case RECEIVED_INFORMATION -> InformationValue.receivedInformation(new net.methanium.veiled.game.information.ReceivedInformationValue(
                uuid(buffer), buffer.readEnum(net.methanium.veiled.game.information.ObservationType.class),
                InformationSubjectCodec.CODEC.decode(buffer), CODEC.decode(buffer), string(buffer)));
        };
    }
}
