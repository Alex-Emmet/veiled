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
import io.netty.buffer.Unpooled;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.map.model.position.PositionKind;
import net.methanium.veiled.infrastructure.navigation.search.NavigationRoute;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationRoutePayload;
import net.methanium.veiled.network.view.gameplay.participant.PositionView;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

class NavigationRoutePayloadTest {
    @Test void roundTripsElevationAndExplicitClearing() {
        for (var route : List.of(NavigationRoute.EMPTY, new NavigationRoute(List.of(
                new Vec3(1, 64, 3), new Vec3(1.5, 64.5, 3), new Vec3(2, 65, 3))))) {
            var original = new NavigationRoutePayload(UUID.randomUUID(), MatchPhase.RETURN_HOME,
                new PositionView(PositionKind.HOUSE, "veiled:match", 2, 65, 3, 1, 0, false), route);
            var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
            try {
                NavigationRoutePayload.CODEC.encode(buffer, original);
                assertEquals(original, NavigationRoutePayload.CODEC.decode(buffer));
                assertEquals(0, buffer.readableBytes());
            } finally {
                buffer.release();
            }
        }
    }
}
