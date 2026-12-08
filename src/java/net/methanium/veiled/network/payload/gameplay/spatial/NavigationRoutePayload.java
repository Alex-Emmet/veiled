package net.methanium.veiled.network.payload.gameplay.spatial;

import java.util.ArrayList;
import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.map.model.position.PositionKind;
import net.methanium.veiled.network.view.gameplay.participant.PositionView;
import net.methanium.veiled.spatial.navigation.NavigationRoute;
import net.methanium.veiled.spatial.navigation.TraversalType;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.phys.Vec3;

/** Personal guidance. An empty route clears it. */
public record NavigationRoutePayload(UUID matchId, MatchPhase phase, PositionView destination, NavigationRoute route)
        implements CustomPacketPayload {
    public static final Type<NavigationRoutePayload> TYPE = new Type<>(Veiled.id("navigation_route"));
    public static final StreamCodec<RegistryFriendlyByteBuf, NavigationRoutePayload> CODEC =
        StreamCodec.of(NavigationRoutePayload::write, NavigationRoutePayload::read);

    private static void write(RegistryFriendlyByteBuf buffer, NavigationRoutePayload payload) {
        buffer.writeUUID(payload.matchId());
        buffer.writeEnum(payload.phase());
        PositionView target = payload.destination();
        buffer.writeEnum(target.kind());
        buffer.writeUtf(target.levelId());
        buffer.writeDouble(target.x());
        buffer.writeDouble(target.y());
        buffer.writeDouble(target.z());
        buffer.writeDouble(target.radius());
        buffer.writeVarInt(payload.route().waypoints().size());
        for (Vec3 point : payload.route().waypoints()) {
            if (!Double.isFinite(point.x) || !Double.isFinite(point.y) || !Double.isFinite(point.z)) throw new IllegalArgumentException("Invalid navigation waypoint");
            buffer.writeDouble(point.x);
            buffer.writeDouble(point.y);
            buffer.writeDouble(point.z);
        }
        buffer.writeVarInt(payload.route().segments().size());
        for (var traversal : payload.route().segments()) buffer.writeByte(traversal.id());
    }

    private static NavigationRoutePayload read(RegistryFriendlyByteBuf buffer) {
        UUID match = buffer.readUUID();
        MatchPhase phase = buffer.readEnum(MatchPhase.class);
        var destination = new PositionView(buffer.readEnum(PositionKind.class), buffer.readUtf(), buffer.readDouble(),
            buffer.readDouble(), buffer.readDouble(), buffer.readDouble(), 0, false);
        int size = buffer.readVarInt();
        if (size < 0 || size > NavigationRoute.MAX_WAYPOINTS) throw new IllegalArgumentException("Invalid navigation route size");
        var points = new ArrayList<Vec3>(size);
        for (int i = 0; i < size; i++) {
            Vec3 point = new Vec3(buffer.readDouble(), buffer.readDouble(), buffer.readDouble());
            if (!Double.isFinite(point.x) || !Double.isFinite(point.y) || !Double.isFinite(point.z)) {
                throw new IllegalArgumentException("Invalid navigation waypoint");
            }
            points.add(point);
        }
        int segmentCount = buffer.readVarInt();
        if (segmentCount != Math.max(0, size - 1)) throw new IllegalArgumentException("Invalid navigation segment count");
        var segments = new ArrayList<TraversalType>(segmentCount);
        for (int i = 0; i < segmentCount; i++) segments.add(TraversalType.fromId(buffer.readUnsignedByte()));
        return new NavigationRoutePayload(match, phase, destination, new NavigationRoute(points, segments));
    }

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
