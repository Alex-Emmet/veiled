package net.methanium.veiled.network;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.netty.buffer.Unpooled;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.ability.target.PlayerRoleGuess;
import net.methanium.veiled.game.mechanics.ability.target.SeatDirection;
import net.methanium.veiled.game.mechanics.ability.target.TargetInputKind;
import net.methanium.veiled.network.codec.gameplay.AbilityTargetCodec;
import net.methanium.veiled.network.view.gameplay.participant.AbilityTargetData;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import org.junit.jupiter.api.Test;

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
