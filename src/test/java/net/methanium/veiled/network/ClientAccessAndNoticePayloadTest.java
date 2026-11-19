package net.methanium.veiled.network;

import net.methanium.veiled.game.session.state.*;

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


import static org.junit.jupiter.api.Assertions.*;
import java.util.UUID;
import io.netty.buffer.Unpooled;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.methanium.veiled.network.notice.UiNoticePriority;
import net.methanium.veiled.network.payload.setup.room.LobbySetupAccessPayload;
import net.methanium.veiled.network.payload.match.SplashPayload;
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
