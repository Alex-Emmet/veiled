package net.methanium.veiled.network;

import static org.junit.jupiter.api.Assertions.*;
import io.netty.buffer.Unpooled;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.map.PositionKind;
import net.methanium.veiled.navigation.NavigationRoute;
import net.methanium.veiled.network.payload.gameplay.NavigationRoutePayload;
import net.methanium.veiled.network.view.PositionView;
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
