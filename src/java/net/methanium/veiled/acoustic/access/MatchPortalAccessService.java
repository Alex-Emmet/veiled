package net.methanium.veiled.acoustic.access;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.VeiledSounds;
import net.methanium.veiled.acoustic.AcousticRuntime;
import net.methanium.veiled.acoustic.AcousticTopology;
import net.methanium.veiled.acoustic.PortalDescriptor;
import net.methanium.veiled.acoustic.PortalKind;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.network.payload.KnockTargetsPayload;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.sounds.SoundSource;

/** Derived once after seat assignment; released together with the active match. */
public final class MatchPortalAccessService {
    private static final double KNOCK_RANGE = 16.0;
    private final Map<UUID, Long> nextKnockTick = new HashMap<>();
    private final AcousticTopology topology;
    private final GameSession session;
    private final ServerLevel level;
    private final Set<BlockPos> knockTargets;
    private final Map<UUID, ServerPlayer> notified = new HashMap<>();
    private boolean targetsEnabled;
    private final RoomOwnership ownership;
    private final PortalRoomIndex rooms;
    private final PlayerRoomResolver resolver = new PlayerRoomResolver();

    public MatchPortalAccessService(GameSession session, AcousticTopology topology, ServerLevel level) {
        this.topology = topology;
        this.session = session;
        this.level = level;
        ownership = RoomOwnership.from(session);
        rooms = new PortalRoomIndex(topology);
        knockTargets = topology.portals().stream()
            .filter(portal -> portal.kind() == PortalKind.DOOR)
            .filter(portal -> rooms.rooms(portal.position()).size() > 1)
            .filter(portal -> rooms.rooms(portal.position()).stream().anyMatch(ownership.owners()::containsKey))
            .map(PortalDescriptor::position).collect(Collectors.toUnmodifiableSet());
    }

    public boolean mayOperate(ServerPlayer player, BlockPos pos) {
        return mayOperate(player, pos, player.position());
    }

    /** Navigation evaluates occupancy at the future opening position, not the player's current room. */
    public boolean mayOperate(ServerPlayer player, BlockPos pos, Vec3 openingPosition) {
        var occupied = resolver.occupiedRoom(BlockPos.containing(openingPosition),
            BlockPos.containing(openingPosition.add(0, AcousticRuntime.nightBodyOffset(player), 0)), topology);
        return PortalAccessPolicy.mayOperate(player.getUUID(), occupied, rooms.rooms(pos), ownership);
    }

    public boolean canKnock(ServerPlayer player, ServerLevel level, BlockPos pos) {
        return session.findPlayer(player.getUUID()) != null
            && this.level == level && player.level() == level && !player.isSpectator() && !player.mayBuild()
            && knockTargets.contains(pos) && player.isWithinBlockInteractionRange(pos, 0.0)
            && level.getBlockState(pos).getBlock() instanceof DoorBlock
            && knockingPermitted();
    }

    private boolean knockingPermitted() {
        return !session.finished() && switch (session.phase()) {
            case FREE_DAY, MEETING, RETURN_HOME, NIGHT_SELECTION, NIGHT_RESOLUTION -> true;
            default -> false;
        };
    }

    public boolean knock(ServerPlayer player, BlockPos pos) {
        if (!canKnock(player, player.level(), pos)) return false;
        var connectedRooms = rooms.rooms(pos).stream().filter(ownership.owners()::containsKey)
            .collect(Collectors.toUnmodifiableSet());
        long tick = player.level().getGameTime();
        if (tick < nextKnockTick.getOrDefault(player.getUUID(), Long.MIN_VALUE)) return true;
        nextKnockTick.put(player.getUUID(), tick + 8);
        var state = player.level().getBlockState(pos);
        var bottom = state.getValue(DoorBlock.HALF) == DoubleBlockHalf.UPPER ? pos.below() : pos;
        var origin = Vec3.atBottomCenterOf(bottom).add(0, 1, 0);
        float pitch = 0.9F + player.getRandom().nextFloat() * 0.2F;
        var packet = new ClientboundSoundPacket(VeiledSounds.DOOR_KNOCK, SoundSource.BLOCKS,
            origin.x, origin.y, origin.z, 1.0F, pitch, player.getRandom().nextLong());
        player.connection.send(packet);
        for (var listener : player.level().players()) {
            if (listener.getUUID().equals(player.getUUID())) continue;
            if (session.findPlayer(listener.getUUID()) == null || listener.isSpectator()) continue;
            if (listener.position().distanceToSqr(origin) > KNOCK_RANGE * KNOCK_RANGE) continue;
            var room = resolver.occupiedRoom(listener, topology);
            if (room != null && connectedRooms.contains(room)) listener.connection.send(packet);
        }
        return true;
    }

    public void synchronize() {
        boolean enabled = knockingPermitted();
        if (enabled != targetsEnabled) notified.clear();
        targetsEnabled = enabled;
        // Resolve live connections, including reconnects, from the runtime's current players.
        for (var player : level.players()) {
            if (session.findPlayer(player.getUUID()) == null || notified.get(player.getUUID()) == player) continue;
            ServerPlayNetworking.send(player, new KnockTargetsPayload(level.dimension().identifier(),
                enabled ? knockTargets : Set.of()));
            notified.put(player.getUUID(), player);
        }
    }

    public void release() {
        for (var player : notified.values()) {
            ServerPlayNetworking.send(player, new KnockTargetsPayload(level.dimension().identifier(), Set.of()));
        }
        notified.clear();
        nextKnockTick.clear();
    }

    public RoomOwnership ownership() { return ownership; }
    public PortalRoomIndex rooms() { return rooms; }
}
