package net.methanium.veiled.network.codec.gameplay;

import net.methanium.veiled.network.*;
import net.methanium.veiled.network.codec.cartography.*;
import net.methanium.veiled.network.codec.common.*;
import net.methanium.veiled.network.codec.gameplay.*;
import net.methanium.veiled.network.codec.reference.*;
import net.methanium.veiled.network.codec.setup.*;
import net.methanium.veiled.network.payload.gameplay.action.*;
import net.methanium.veiled.network.payload.gameplay.feedback.*;
import net.methanium.veiled.network.payload.gameplay.meeting.*;
import net.methanium.veiled.network.payload.gameplay.shop.*;
import net.methanium.veiled.network.payload.gameplay.spatial.*;
import net.methanium.veiled.network.payload.setup.map.*;
import net.methanium.veiled.network.payload.setup.room.*;
import net.methanium.veiled.network.payload.setup.roster.*;
import net.methanium.veiled.network.payload.setup.settings.*;
import net.methanium.veiled.network.payload.setup.snapshot.*;
import net.methanium.veiled.network.projection.gameplay.*;
import net.methanium.veiled.network.projection.reference.*;
import net.methanium.veiled.network.receiver.documents.*;
import net.methanium.veiled.network.receiver.gameplay.*;
import net.methanium.veiled.network.receiver.inventory.*;
import net.methanium.veiled.network.receiver.mapeditor.*;
import net.methanium.veiled.network.receiver.photography.*;
import net.methanium.veiled.network.receiver.setup.*;
import net.methanium.veiled.network.receiver.spatial.*;


import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import net.methanium.veiled.game.mechanics.ability.target.PlayerRoleGuess;
import net.methanium.veiled.game.mechanics.ability.target.TargetInputKind;
import net.methanium.veiled.network.view.gameplay.participant.AbilityTargetData;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;

public final class AbilityTargetCodec {
    private AbilityTargetCodec() {}

    public static final StreamCodec<RegistryFriendlyByteBuf, AbilityTargetData> CODEC = StreamCodec.of(
        AbilityTargetCodec::write, AbilityTargetCodec::read);

    private static void write(RegistryFriendlyByteBuf buffer, AbilityTargetData target) {
        buffer.writeEnum(target.kind());
        switch (target.kind()) {
            case NONE -> { }
            case PLAYER -> buffer.writeUUID(target.players().getFirst());
            case PLAYER_LIST -> {
                checkCount(target.players().size());
                buffer.writeVarInt(target.players().size());
                target.players().forEach(buffer::writeUUID);
            }
            case PLAYER_ROLE_GUESS -> {
                buffer.writeUUID(target.players().getFirst());
                buffer.writeUtf(target.roleId(), 128);
            }
            case GUESS_LIST -> {
                checkCount(target.guesses().size());
                buffer.writeVarInt(target.guesses().size());
                for (PlayerRoleGuess guess : target.guesses()) {
                    buffer.writeUUID(guess.player());
                    buffer.writeUtf(guess.roleId(), 128);
                }
            }
            case TEXT -> buffer.writeUtf(target.text(), 1024);
            case ROLE -> buffer.writeUtf(target.roleId(), 128);
            case PLAYER_DIRECTION -> {
                buffer.writeUUID(target.players().getFirst());
                buffer.writeUtf(target.roleId(), 32);
            }
        }
    }

    private static AbilityTargetData read(RegistryFriendlyByteBuf buffer) {
        TargetInputKind kind = buffer.readEnum(TargetInputKind.class);
        return switch (kind) {
            case NONE -> AbilityTargetData.none();
            case PLAYER -> AbilityTargetData.player(buffer.readUUID());
            case PLAYER_LIST -> AbilityTargetData.players(readPlayers(buffer));
            case PLAYER_ROLE_GUESS -> new AbilityTargetData(kind, List.of(buffer.readUUID()),
                buffer.readUtf(128), List.of(), null);
            case GUESS_LIST -> {
                int count = readCount(buffer);
                List<PlayerRoleGuess> guesses = new ArrayList<>(count);
                for (int index = 0; index < count; index++)
                    guesses.add(new PlayerRoleGuess(buffer.readUUID(), buffer.readUtf(128)));
                yield new AbilityTargetData(kind, List.of(), null, guesses, null);
            }
            case TEXT -> new AbilityTargetData(kind, List.of(), null, List.of(), buffer.readUtf(1024));
            case ROLE -> new AbilityTargetData(kind, List.of(), buffer.readUtf(128), List.of(), null);
            case PLAYER_DIRECTION -> new AbilityTargetData(kind, List.of(buffer.readUUID()),
                buffer.readUtf(32), List.of(), null);
        };
    }

    private static List<UUID> readPlayers(RegistryFriendlyByteBuf buffer) {
        int count = readCount(buffer);
        List<UUID> players = new ArrayList<>(count);
        for (int index = 0; index < count; index++) players.add(buffer.readUUID());
        return players;
    }

    private static int readCount(RegistryFriendlyByteBuf buffer) {
        int count = buffer.readVarInt();
        checkCount(count);
        return count;
    }

    private static void checkCount(int count) {
        if (count < 0 || count > 64) throw new IllegalArgumentException("Invalid target count: " + count);
    }
}
