package net.methanium.veiled.acoustic.access;

import net.methanium.veiled.acoustic.AcousticTopology;
import net.methanium.veiled.game.GameSession;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.minecraft.core.Holder;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;

/** Derived once after seat assignment; released together with the active match. */
public final class MatchPortalAccessService {
    private static final Holder<SoundEvent> DOOR_KNOCK = Holder.direct(
        SoundEvent.createVariableRangeEvent(Identifier.fromNamespaceAndPath("veiled", "door_knock")));
    private static final double KNOCK_RANGE = 16.0;
    private final java.util.Map<java.util.UUID, Long> nextKnockTick = new java.util.HashMap<>();
    private final AcousticTopology topology;
    private final RoomOwnership ownership;
    private final PortalRoomIndex rooms;
    private final PlayerRoomResolver resolver = new PlayerRoomResolver();

    public MatchPortalAccessService(GameSession session, AcousticTopology topology) {
        this.topology = topology;
        ownership = RoomOwnership.from(session);
        rooms = new PortalRoomIndex(topology);
    }

    public boolean mayOperate(ServerPlayer player, BlockPos pos) {
        return mayOperate(player, pos, player.position());
    }

    /** Navigation evaluates occupancy at the future opening position, not the player's current room. */
    public boolean mayOperate(ServerPlayer player, BlockPos pos, Vec3 openingPosition) {
        var occupied = resolver.occupiedRoom(BlockPos.containing(openingPosition),
            BlockPos.containing(openingPosition.add(0, net.methanium.veiled.acoustic.AcousticRuntime.nightBodyOffset(player), 0)), topology);
        return PortalAccessPolicy.mayOperate(player.getUUID(), occupied, rooms.rooms(pos), ownership);
    }

    public void knock(ServerPlayer player, BlockPos pos) {
        var connectedRooms = rooms.rooms(pos);
        if (connectedRooms.isEmpty()) return;
        long tick = player.level().getGameTime();
        if (tick < nextKnockTick.getOrDefault(player.getUUID(), Long.MIN_VALUE)) return;
        nextKnockTick.put(player.getUUID(), tick + 8);
        var state = player.level().getBlockState(pos);
        var bottom = state.getValue(net.minecraft.world.level.block.DoorBlock.HALF)
            == net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER ? pos.below() : pos;
        var origin = Vec3.atBottomCenterOf(bottom).add(0, 1, 0);
        float pitch = 0.9F + player.getRandom().nextFloat() * 0.2F;
        var packet = new ClientboundSoundPacket(DOOR_KNOCK, SoundSource.BLOCKS,
            origin.x, origin.y, origin.z, 1.0F, pitch, player.getRandom().nextLong());
        for (var listener : player.level().players()) {
            if (listener.position().distanceToSqr(origin) > KNOCK_RANGE * KNOCK_RANGE) continue;
            var room = resolver.occupiedRoom(listener, topology);
            if (room != null && connectedRooms.contains(room)) listener.connection.send(packet);
        }
    }

    public RoomOwnership ownership() { return ownership; }
    public PortalRoomIndex rooms() { return rooms; }
}
