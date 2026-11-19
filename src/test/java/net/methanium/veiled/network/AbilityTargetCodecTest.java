package net.methanium.veiled.network;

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


import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.netty.buffer.Unpooled;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.ability.target.PlayerRoleGuess;
import net.methanium.veiled.game.mechanics.ability.target.TargetInputKind;
import net.methanium.veiled.game.mechanics.ability.target.SeatDirection;
import net.methanium.veiled.network.view.gameplay.participant.AbilityTargetData;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;

class AbilityTargetCodecTest {
    @Test
    void roundTripsEachTargetKind() {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        for (AbilityTarget target : List.<AbilityTarget>of(
                new AbilityTarget.NoTarget(),
                new AbilityTarget.PlayerTarget(first),
                new AbilityTarget.PlayerListTarget(List.of(first, second)),
                new AbilityTarget.PlayerRoleGuessTarget(first, "villager"),
                new AbilityTarget.GuessListTarget(List.of(new PlayerRoleGuess(first, "villager"),
                    new PlayerRoleGuess(second, "demon"))),
                new AbilityTarget.TextTarget("a message"),
                new AbilityTarget.RoleTarget("chef"),
                new AbilityTarget.PlayerDirectionTarget(first, SeatDirection.COUNTERCLOCKWISE))) {
            RegistryFriendlyByteBuf buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
            try {
                AbilityTargetCodec.CODEC.encode(buffer, AbilityTargetData.from(target));
                assertEquals(target, AbilityTargetCodec.CODEC.decode(buffer).toDomain());
            } finally {
                buffer.release();
            }
        }
    }

    @Test
    void rejectsOversizedTargetLists() {
        for (TargetInputKind kind : List.of(TargetInputKind.PLAYER_LIST, TargetInputKind.GUESS_LIST)) {
            RegistryFriendlyByteBuf buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
            try {
                buffer.writeEnum(kind);
                buffer.writeVarInt(65);
                assertThrows(IllegalArgumentException.class, () -> AbilityTargetCodec.CODEC.decode(buffer));
            } finally {
                buffer.release();
            }
        }
    }

    @Test
    void rejectsEncodingListsThatCannotBeDecoded() {
        UUID player = UUID.randomUUID();
        List<UUID> players = java.util.Collections.nCopies(65, player);
        RegistryFriendlyByteBuf buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            assertThrows(IllegalArgumentException.class,
                () -> AbilityTargetCodec.CODEC.encode(buffer, AbilityTargetData.players(players)));
        } finally {
            buffer.release();
        }
    }
}
