package net.methanium.veiled.network;

import static org.junit.jupiter.api.Assertions.*;

import io.netty.buffer.Unpooled;
import java.util.UUID;
import net.methanium.veiled.network.notice.UiNoticePriority;
import net.methanium.veiled.network.payload.match.SplashPayload;
import net.methanium.veiled.network.payload.setup.room.LobbySetupAccessPayload;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import org.junit.jupiter.api.Test;

class ClientAccessAndNoticePayloadTest {
    @Test void accessPolicyRoundTripsIndependentBooleans() {
        for (boolean setup : new boolean[] {false, true}) for (boolean restricted : new boolean[] {false, true}) {
            var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
            try {
                var payload = new LobbySetupAccessPayload(setup, restricted);
                LobbySetupAccessPayload.CODEC.encode(buffer, payload);
                assertEquals(payload, LobbySetupAccessPayload.CODEC.decode(buffer));
                assertEquals(0, buffer.readableBytes());
            } finally { buffer.release(); }
        }
    }

    @Test void noticesCarryStableIdentityPriorityGroupAndMatch() {
        for (var priority : UiNoticePriority.values()) {
            var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
            try {
                var payload = new SplashPayload("title", "subtitle", "argument", 40, priority, "phase", "123", UUID.randomUUID(),
                    net.methanium.veiled.game.session.state.MatchPhase.NIGHT_SELECTION);
                SplashPayload.CODEC.encode(buffer, payload);
                assertEquals(payload, SplashPayload.CODEC.decode(buffer));
                assertEquals(0, buffer.readableBytes());
            } finally { buffer.release(); }
        }
    }

    @Test void unknownPriorityIsRejected() {
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            buffer.writeUtf("title"); buffer.writeUtf(""); buffer.writeUtf(""); buffer.writeVarLong(40);
            buffer.writeUtf("NOT_A_PRIORITY"); buffer.writeUtf("phase"); buffer.writeUtf("phase:123"); buffer.writeUUID(UUID.randomUUID());
            assertThrows(IllegalArgumentException.class, () -> SplashPayload.CODEC.decode(buffer));
        } finally { buffer.release(); }
    }
}
