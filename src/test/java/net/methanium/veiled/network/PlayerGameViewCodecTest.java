package net.methanium.veiled.network;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.netty.buffer.Unpooled;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.game.ability.TargetSpec;
import net.methanium.veiled.game.meeting.MeetingState;
import net.methanium.veiled.network.view.*;

class PlayerGameViewCodecTest {
    @Test
    void roundTripsMeetingActionsWithoutShiftingLaterFields() {
        UUID nominee = UUID.randomUUID();
        for (EarlyEndVoteView earlyEnd : List.of(new EarlyEndVoteView(true, false, 73),
                new EarlyEndVoteView(false, true, 0), EarlyEndVoteView.inactive())) {
            PlayerGameView original = new PlayerGameView(UUID.randomUUID(), UUID.randomUUID(), MatchPhase.MEETING,
                4, 852, new RolePublicView("test", "test", "test", "test", "test", "GOOD", "VILLAGER", 0, 0, 0),
                List.of(), true, false, false, 2, List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                new RosterConfigurationView(5, 1, 1, 1), List.of(), null,
                new NominationView(true, 2, TargetSpec.publicPlayer(true, true), List.of(nominee)), earlyEnd,
                new TableLayoutView(8, 2), new MeetingPublicView(MeetingState.DISCUSSION, null, List.of(nominee), 852, 0),
                new PrivateVoteView(false, 0), new ClientTimingView(20, 40),
                new GameResultView("GOOD", "test", "test", List.of()));
            RegistryFriendlyByteBuf buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
            try {
                PlayerGameViewCodec.CODEC.encode(buffer, original);
                assertEquals(original, PlayerGameViewCodec.CODEC.decode(buffer));
                assertEquals(0, buffer.readableBytes());
            } finally {
                buffer.release();
            }
        }
    }
}
