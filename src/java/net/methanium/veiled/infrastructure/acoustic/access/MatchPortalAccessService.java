package net.methanium.veiled.infrastructure.acoustic.access;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.server.observer.*;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.VeiledSounds;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticRuntime;
import net.methanium.veiled.spatial.geometry.AcousticRoomId;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.network.payload.gameplay.spatial.KnockAvailabilityPayload;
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
    private static final int KNOCK_COOLDOWN_TICKS = 4;
    private final Map<UUID, Long> nextKnockTick = new HashMap<>();
    private final AcousticTopology topology;
    private final PortalProjectionTransport pageTransport;
    private MatchPortalStateController sampledStates;
    private boolean preparing;
    public record Preparation(Object identity, UUID request, net.methanium.veiled.spatial.portal.PortalProjectionHeader header,
            java.util.Set<net.methanium.veiled.spatial.portal.PortalProjectionHeader.Address> required, boolean installed) {
        public Preparation { required = java.util.Set.copyOf(required); }
    }
    private record RequiredProjection(UUID request, net.methanium.veiled.spatial.portal.PortalProjectionHeader header,
            java.util.Set<net.methanium.veiled.spatial.portal.PortalProjectionHeader.Address> required) {}
    private record PolicyInput(net.methanium.veiled.game.session.state.MatchPhase phase, boolean home, boolean administrator,
            MatchPortalStateController states, long revision) {}
    private record CachedProjection(PolicyInput input, net.methanium.veiled.spatial.portal.PortalProjectionSnapshot projection) {}
    private final Map<UUID, CachedProjection> projections = new HashMap<>();
    private final GameSession session;
    private final ServerLevel level;
    private final Map<UUID, ServerPlayer> notified = new HashMap<>();
    private final Map<UUID, PortalDelivery> portalDeliveries = new HashMap<>();
    private boolean targetsEnabled;
    private final RoomOwnership ownership;
    private final PortalRoomIndex rooms;
    private final Map<BlockPos, MatchPortalGeometryValidator.Entrance> entrances = new java.util.LinkedHashMap<>();
    private final PlayerRoomResolver resolver = new PlayerRoomResolver();
    private final DoorSpaceResolver doorSpaces;
    private final Map<BlockPos, AcousticTopology.KnownRoom> entranceRooms;
    private record PortalDelivery(ServerPlayer player,
            net.methanium.veiled.network.payload.gameplay.spatial.PortalInteractionSnapshotPayload signature,
            long revision) {}

    public MatchPortalAccessService(GameSession session, AcousticTopology topology, ServerLevel level) {
        this(session, topology, level, MatchPortalGeometryValidator.plan(topology, RoomOwnership.from(session).owners().keySet()));
    }

    public MatchPortalAccessService(GameSession session, AcousticTopology topology, ServerLevel level,
            MatchPortalGeometryValidator.Plan plan) {
        this.topology = topology;
        this.session = session;
        this.level = level;
        ownership = RoomOwnership.from(session);
        rooms = topology.portalRooms();
        entranceRooms = plan.entranceRooms();
        for (var entrance : plan.entrances()) entrances.put(entrance.portal().position(), entrance);
        doorSpaces = new DoorSpaceResolver(level, portal -> {
            var entrance = entrances.get(portal.position());
            if (entrance != null) return new DoorRoomSides(entrance.interior(), entrance.exterior());
            if (topology.paged()) return null;
            return DoorRoomSides.resolve(topology, portal.doorHalf() == DoubleBlockHalf.UPPER
                ? portal.position().below() : portal.position());
        });
        pageTransport = new PortalProjectionTransport(session.matchId().value(),
            (player, signature) -> signature.equals(portalProjection(player, sampledStates, session.phase())),
            () -> sampledStates == null ? 0 : sampledStates.policyRevision());
    }

    public void beginPreparation() {
        preparing = true;
        pageTransport.staged(true);
    }

    public void adoptPrepared() {
        preparing = false;
        pageTransport.staged(false);
    }

    public Preparation preparation(ServerPlayer player, AcousticRoomId house, AcousticRoomId occupied) {
        var projection = portalProjection(player, sampledStates, session.phase());
        if (!ServerPlayNetworking.canSend(player, net.methanium.veiled.network.payload.match.MatchPortalLoadingPayload.TYPE))
            return new Preparation(projection, null, null, java.util.Set.of(), true);
        var required = new java.util.HashSet<net.methanium.veiled.spatial.portal.PortalProjectionHeader.Address>();
        for (var entrance : entrances.values()) {
            var portal = entrance.portal();
            if (portal.kind() == net.methanium.veiled.infrastructure.acoustic.geometry.PortalKind.DOOR
                    && portal.doorHalf() == DoubleBlockHalf.LOWER && !portal.decorative()
                    && (entrance.connected().contains(house) || occupied != null && entrance.connected().contains(occupied)))
                required.add(net.methanium.veiled.spatial.portal.PortalProjectionHeader.Address.containing(portal.position()));
        }
        if (required.size() > 128) throw new IllegalStateException("Required local portal coverage exceeds the installation allowance");
        var ready = pageTransport.preparation(player, required);
        if (ready == null) return null;
        var included = required.stream().filter(ready.header().coverage()::contains).collect(java.util.stream.Collectors.toUnmodifiableSet());
        var identity = new RequiredProjection(ready.request(), ready.header(), included);
        return new Preparation(identity, ready.request(), ready.header(), included, ready.installed());
    }

    public boolean mayOperate(ServerPlayer player, BlockPos pos) {
        return mayOperate(player, pos, player.position());
    }

    /** Navigation evaluates occupancy at the future opening position, not the player's current room. */
    public boolean mayOperate(ServerPlayer player, BlockPos pos, Vec3 openingPosition) {
        if (!isProtectedBoundary(pos)) return true;
        if (session.phase() == net.methanium.veiled.game.session.state.MatchPhase.RETURN_HOME)
            return !session.home(player.getUUID());
        var box = player.getBoundingBox().move(openingPosition.subtract(player.position()));
        var entrance = entrances.get(pos);
        var portal = entrance.portal();
        var occupied = resolver.occupiedRoom(player, openingPosition, box, this::portalAt, this::roomAt, doorSpaces);
        if (portal != null && portal.kind() == net.methanium.veiled.infrastructure.acoustic.geometry.PortalKind.DOOR) {
            var side = doorSpaces.classify(portal, box);
            boolean owner = entrance.connected().stream().anyMatch(room -> ownership.owners()
                .get(room) != null && ownership.owners().get(room).equals(player.getUUID()));
            if (side == DoorSide.OVERLAPPING && !owner) return false;
        }
        return PortalAccessPolicy.mayOperate(player.getUUID(), occupied, entrance.connected(), ownership);
    }

    private net.methanium.veiled.infrastructure.acoustic.geometry.PortalDescriptor portalAt(BlockPos pos) {
        var entrance = entrances.get(pos);
        return entrance == null ? topology.portalAt(pos) : entrance.portal();
    }

    private AcousticRoomId roomAt(BlockPos pos) {
        var known = entranceRooms.get(pos);
        return known == null ? topology.roomAt(pos) : known.room();
    }

    public boolean isProtectedBoundary(BlockPos pos) {
        var entrance = entrances.get(pos);
        return entrance != null && entrance.connected().stream().anyMatch(ownership.owners()::containsKey);
    }

    public boolean canKnock(ServerPlayer player, ServerLevel level, BlockPos pos) {
        return session.findPlayer(player.getUUID()) != null && !session.finished()
            && this.level == level && player.level() == level && !player.isSpectator() && !player.mayBuild()
            && player.isWithinBlockInteractionRange(pos, 0.0)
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
        long tick = player.level().getGameTime();
        if (tick < nextKnockTick.getOrDefault(player.getUUID(), Long.MIN_VALUE)) return true;
        BlockPos base = doorBase(level, pos);
        var entrance = entrances.get(base);
        var readyRooms = entrance == null ? rooms.roomsIfReady(base) : java.util.Optional.of(entrance.connected());
        if (readyRooms.isEmpty()) {
            AcousticRuntime.requestPortalGeometry(level, base);
            return false;
        }

        nextKnockTick.put(player.getUUID(), tick + KNOCK_COOLDOWN_TICKS);
        var connectedRooms = readyRooms.orElseThrow();
        var origin = Vec3.atBottomCenterOf(base).add(0, 1, 0);
        float pitch = 0.9F + player.getRandom().nextFloat() * 0.2F;
        var packet = new ClientboundSoundPacket(VeiledSounds.DOOR_KNOCK, SoundSource.BLOCKS,
            origin.x, origin.y, origin.z, 1.0F, pitch, player.getRandom().nextLong());
        player.connection.send(packet);
        for (var listener : player.level().players()) {
            if (listener.getUUID().equals(player.getUUID())) continue;
            if (session.findPlayer(listener.getUUID()) == null || listener.isSpectator()) continue;
            if (listener.position().distanceToSqr(origin) > KNOCK_RANGE * KNOCK_RANGE) continue;
            if (connectedRooms.isEmpty()) {
                listener.connection.send(packet);
                continue;
            }
            var room = resolver.occupiedRoom(listener, topology);
            if (room != null && connectedRooms.contains(room)) listener.connection.send(packet);
        }
        return true;
    }

    private static BlockPos doorBase(ServerLevel level, BlockPos hitPos) {
        var state = level.getBlockState(hitPos);
        if (!(state.getBlock() instanceof DoorBlock)) throw new IllegalArgumentException("Knock target is not a door: " + hitPos);
        return state.getValue(DoorBlock.HALF) == DoubleBlockHalf.UPPER ? hitPos.below() : hitPos;
    }

    public void synchronize(MatchPortalStateController states, net.methanium.veiled.game.session.state.MatchPhase phase) {
        sampledStates = states;
        boolean enabled = !preparing && knockingPermitted();
        if (enabled != targetsEnabled) notified.clear();
        targetsEnabled = enabled;
        var present = level.players().stream().map(ServerPlayer::getUUID)
            .collect(java.util.stream.Collectors.toSet());
        notified.keySet().retainAll(present);
        portalDeliveries.keySet().retainAll(present);
        projections.keySet().retainAll(present);
        pageTransport.retain(present);
        // Resolve live connections, including reconnects, from the runtime's current players.
        for (var player : level.players()) {
            if (session.findPlayer(player.getUUID()) == null || notified.get(player.getUUID()) == player) continue;
            ServerPlayNetworking.send(player, new KnockAvailabilityPayload(level.dimension().identifier(), enabled));
            notified.put(player.getUUID(), player);
        }
        for (var player : level.players()) {
            var projection = portalProjection(player, states, phase);
            if (pageTransport.synchronize(player, projection, states == null ? 0 : states.policyRevision())) continue;
            if (preparing) continue;
            var signature = projection.legacy(0);
            var previous = portalDeliveries.get(player.getUUID());
            if (previous != null && previous.player() == player && previous.signature().equals(signature)) continue;
            long revision = previous == null ? 0 : previous.revision() + 1;
            var snapshot = projection.legacy(revision);
            ServerPlayNetworking.send(player, snapshot);
            portalDeliveries.put(player.getUUID(), new PortalDelivery(player, signature, revision));
        }
    }

    public void synchronize() {
        synchronize(null, session.phase());
    }

    private net.methanium.veiled.spatial.portal.PortalProjectionSnapshot portalProjection(
            ServerPlayer player, MatchPortalStateController states, net.methanium.veiled.game.session.state.MatchPhase phase) {
        boolean adminBypass = net.methanium.veiled.server.observer.ObserverInteractionPolicy.administrator(player,
            net.methanium.veiled.server.ServerRuntime.get(level.getServer()));
        var input = new PolicyInput(phase, session.home(player.getUUID()), adminBypass, states, states == null ? 0 : states.policyRevision());
        var previous = projections.get(player.getUUID());
        if (previous != null && previous.input().equals(input)) return previous.projection();
        var doors = new java.util.ArrayList<net.methanium.veiled.network.payload.gameplay.spatial.PortalInteractionSnapshotPayload.DoorInteractionRule>();
        for (var entrance : entrances.values()) {
            var portal = entrance.portal();
            if (portal.kind() != net.methanium.veiled.infrastructure.acoustic.geometry.PortalKind.DOOR || portal.decorative()
                    || portal.doorHalf() != DoubleBlockHalf.LOWER) continue;
            var connected = entrance.connected();
            if (connected.stream().noneMatch(ownership.owners()::containsKey)) continue;
            var sides = new DoorRoomSides(entrance.interior(), entrance.exterior());
            doors.add(new net.methanium.veiled.network.payload.gameplay.spatial.PortalInteractionSnapshotPayload.DoorInteractionRule(
                portal.position(), portal.referenceFace(), portal.closedPanelFace(),
                player.getUUID().equals(ownership.owners().get(sides.interior()))
                    || player.getUUID().equals(ownership.owners().get(sides.exterior())),
                ownership.owners().containsKey(sides.interior()), ownership.owners().containsKey(sides.exterior()),
                states != null && states.isBreached(portal.position())));
        }
        boolean locked = phase == net.methanium.veiled.game.session.state.MatchPhase.STARTING
            || phase == net.methanium.veiled.game.session.state.MatchPhase.NIGHT_SELECTION
            || phase == net.methanium.veiled.game.session.state.MatchPhase.NIGHT_RESOLUTION || input.home();
        var projection = new net.methanium.veiled.spatial.portal.PortalProjectionSnapshot(
            session.matchId().value(), level.dimension().identifier(), phase, locked, adminBypass, doors);
        projections.put(player.getUUID(), new CachedProjection(input, projection));
        return projection;
    }

    public void release() {
        pageTransport.release();
        var pendingPortalNotifications = java.util.List.copyOf(portalDeliveries.values());
        var pendingKnockNotifications = java.util.List.copyOf(notified.values());

        portalDeliveries.clear();
        projections.clear();
        notified.clear();
        nextKnockTick.clear();
        targetsEnabled = false;

        for (var delivery : pendingPortalNotifications) {
            ServerPlayer player = delivery.player();
            if (!player.connection.isAcceptingMessages()) continue;
            try {
                ServerPlayNetworking.send(player,
                    new net.methanium.veiled.network.payload.gameplay.spatial.PortalInteractionSnapshotPayload(
                        session.matchId().value(), level.dimension().identifier(), delivery.revision() + 1,
                        session.phase(), false, false, java.util.List.of()));
            } catch (RuntimeException failure) {
                logReleaseNotificationFailure(player, "portal-policy", failure);
            }
        }

        for (ServerPlayer player : pendingKnockNotifications) {
            if (!player.connection.isAcceptingMessages()) continue;
            try {
                ServerPlayNetworking.send(player,
                    new KnockAvailabilityPayload(level.dimension().identifier(), false));
            } catch (RuntimeException failure) {
                logReleaseNotificationFailure(player, "knock-availability", failure);
            }
        }
    }

    private void logReleaseNotificationFailure(ServerPlayer player, String operation, RuntimeException failure) {
        net.methanium.veiled.Veiled.LOGGER.warn("Could not send {} cleanup for match {} to {}",
            operation, session.matchId(), player.getUUID(), failure);
    }

    public RoomOwnership ownership() { return ownership; }

    public java.util.Set<AcousticRoomId> connectedRooms(BlockPos pos) {
        var entrance = entrances.get(pos);
        return entrance == null ? rooms.rooms(pos) : entrance.connected();
    }
}
