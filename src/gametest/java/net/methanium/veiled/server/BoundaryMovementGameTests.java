package net.methanium.veiled.server;

import java.util.List;
import java.util.Set;
import java.util.function.BiConsumer;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.methanium.veiled.map.model.position.PositionKind;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.position.PositionAssignments;
import net.methanium.veiled.position.PositionTiming;
import net.methanium.veiled.position.boundary.BoundaryVector;
import net.methanium.veiled.position.boundary.BoundaryVolume;
import net.methanium.veiled.position.boundary.CompiledMovementPlan;
import net.methanium.veiled.server.runtime.MapBoundaryController;
import net.methanium.veiled.server.spatial.PlayerMovementPlan;
import net.methanium.veiled.server.spatial.ServerBoundaryCollision;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.phys.Vec3;

public final class BoundaryMovementGameTests {
    private static final double MAP_RADIUS = 32;

    @GameTest public void freeDayWallClipsMovementAndSlidesWithoutRecovery(GameTestHelper helper) {
        participate(helper, (match, player) -> {
            var spawn = match.world.definition().daySpawn();
            placeAtGap(player, plan(match, player), 0.5);
            double y = player.getY();
            player.move(MoverType.PLAYER, new Vec3(1.0, -0.25, 0));
            var plan = plan(match, player);
            helper.assertTrue(plan.contains(ServerBoundaryCollision.body(player.getBoundingBox())), "Walking into the wall must stop at it");
            helper.assertTrue(player.getX() > spawn.x() + MAP_RADIUS - 0.5, "The body must reach the physical wall");
            helper.assertTrue(Math.abs(player.getY() - (y - 0.25)) < 1.0e-9, "A horizontal wall must not erase vertical motion");
            helper.assertTrue(player.horizontalCollision && !player.onGround(), "Wall contact sets horizontal collision only");

            double z = player.getZ();
            player.move(MoverType.PLAYER, new Vec3(0.5, 0, 0.5));
            helper.assertTrue(player.getZ() - z > 0.4, "Diagonal movement must slide along the wall");
            helper.assertTrue(plan.contains(ServerBoundaryCollision.body(player.getBoundingBox())), "Sliding must stay inside the boundary");

            var contact = player.position();
            MapBoundaryController.enforce(match.manager.server, match.session, match.world);
            helper.assertTrue(player.position().equals(contact), "Ordinary wall contact must not trigger recovery");
        });
        helper.succeed();
    }

    @GameTest public void packetHandlerCannotAcceptTheUnclippedClaim(GameTestHelper helper) {
        participate(helper, (match, player) -> {
            player.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
            placeAtGap(player, plan(match, player), 0.15);
            acknowledgeTeleport(player);
            helper.assertTrue(awaitingTeleport(player) == null, "The probe must start with an acknowledged pose");
            // Within vanilla's moved-wrongly tolerance, so only the boundary gate prevents the snap to the claim.
            double claimed = player.getX() + 0.35;
            player.connection.handleMovePlayer(new ServerboundMovePlayerPacket.Pos(claimed, player.getY(), player.getZ(), false, false));
            helper.assertTrue(player.getX() < claimed - 0.1, "The server must keep the clipped pose");
            helper.assertTrue(plan(match, player).contains(ServerBoundaryCollision.body(player.getBoundingBox())),
                "The accepted pose must satisfy the boundary");
            helper.assertTrue(awaitingTeleport(player) != null, "The client must be resynchronized to the clipped pose");
        });
        helper.succeed();
    }

    @GameTest public void pendingSeatDoesNotRestrictUntilVerifiedArrival(GameTestHelper helper) {
        participate(helper, (match, player) -> {
            var spawn = match.world.definition().daySpawn();
            var seat = new PositionRegion(spawn.x() + 5, spawn.y(), spawn.z(), 0, 0, 1.5);
            var positions = match.session.positionController();
            positions.assignAndTransition(player.getUUID(), PositionAssignments.containAfterArrival(PositionKind.MEETING_SEAT, seat),
                match.session.currentTick(), new PositionTiming(200));
            helper.assertTrue(volumes(match, player).stream().noneMatch(volume -> volume.id().equals("seat")),
                "A pending destination must not install a collider");

            player.move(MoverType.PLAYER, new Vec3(5, 0, 0));
            ServerBoundaryCollision.accepted(player);
            helper.assertTrue(positions.containmentActive(player.getUUID()), "Accepted arrival must latch containment");
            helper.assertTrue(volumes(match, player).stream().anyMatch(volume -> volume.id().equals("seat")),
                "Verified arrival must install the seat collider");
            player.move(MoverType.PLAYER, new Vec3(3, 0, 0));
            helper.assertTrue(player.getX() < seat.x() + seat.radius(), "The seat wall must stop the body");
            helper.assertTrue(positions.transition(player.getUUID()) == null, "Arrival must clear the deadline");
        });
        helper.succeed();
    }

    @GameTest public void publishedNightRoomClipsAFullBodyBeforeRecovery(GameTestHelper helper) {
        participate(helper, (match, player) -> {
            var host = (net.methanium.veiled.server.match.MinecraftMatchHost) match.session.host();
            var house = match.world.definition().daySpawn();
            var room = host.acoustics().topology().locateRoom(house);
            net.methanium.veiled.game.session.state.AcousticSessionFixture.phase(match.session,
                net.methanium.veiled.game.session.state.MatchPhase.RETURN_HOME);
            var positions = match.session.positionController();
            positions.assign(player.getUUID(), PositionAssignments.hardRoom(PositionKind.HOUSE, house, room));
            var before = player.position();
            player.move(MoverType.PLAYER, new Vec3(12, 0, 0));
            helper.assertTrue(player.horizontalCollision, "The published room edge must produce collision");
            helper.assertTrue(player.getX() > before.x + 7 && player.getX() < before.x + 8.5,
                "The player's leading side must stop before leaving the room");
            var contact = player.position();
            positions.tick(match.session.currentTick());
            helper.assertTrue(player.position().equals(contact), "Ordinary room contact must not trigger restoration");
        });
        helper.succeed();
    }

    @GameTest public void movingMinecartCannotCarryRiderThroughBoundary(GameTestHelper helper) {
        participate(helper, (match, player) -> {
            var boundary = plan(match, player);
            placeAtGap(player, boundary, .75);
            var cart = new net.minecraft.world.entity.vehicle.minecart.Minecart(net.minecraft.world.entity.EntityTypes.MINECART, player.level());
            cart.setPos(player.position());
            player.level().addFreshEntity(cart);
            try {
                helper.assertTrue(player.startRiding(cart, true, false), "The participant must be able to mount the minecart");
                cart.move(MoverType.SELF, new Vec3(.25, 0, 0));
                double legalX = cart.getX();
                cart.move(MoverType.SELF, new Vec3(2, 0, 0));
                helper.assertTrue(cart.getX() == legalX, "A vehicle cannot move its rider through an active wall");
                cart.positionRider(player);
                helper.assertTrue(boundary.contains(ServerBoundaryCollision.body(player.getBoundingBox())),
                    "The rider must still fit inside the boundary");
            } finally {
                player.stopRiding();
                cart.discard();
            }
        });
        helper.succeed();
    }

    @GameTest public void observerReceivesTheMapBorderWhileParticipantHasAnActiveSeat(GameTestHelper helper) {
        participate(helper, (match, participant) -> {
            var seat = match.world.definition().daySpawn();
            match.session.positionController().assignAndTransition(participant.getUUID(),
                PositionAssignments.containAfterArrival(PositionKind.MEETING_SEAT, seat),
                match.session.currentTick(), new PositionTiming(200));
            ServerBoundaryCollision.accepted(participant);
            helper.assertTrue(volumes(match, participant).stream().anyMatch(volume -> volume.id().equals("seat")),
                "The participant must have an active private seat");
            var observer = ObserverTestMatch.player(match.manager, "BoundaryObserver");
            try {
                match.manager.observerCoordinator.observe(observer, net.methanium.veiled.audience.ObserverMode.NORMAL);
                match.manager.boundaries().refreshAll();
                var projected = match.manager.boundaries().installed(observer).orElseThrow();
                helper.assertTrue(projected.snapshot().volumes().equals(List.of(PlayerMovementPlan.mapVolume(match.world.definition()))),
                    "The observer must receive only the gameplay area boundary");
            } finally {
                match.manager.observerCoordinator.evacuateMatch(match.session.matchId());
                observer.level().getServer().getPlayerList().remove(observer);
            }
        });
        helper.succeed();
    }

    private static void participate(GameTestHelper helper, BiConsumer<ObserverTestMatch, ServerPlayer> scenario) {
        var level = helper.getLevel();
        var manager = ServerRuntime.get(level.getServer());
        var player = ObserverTestMatch.player(manager, "BoundaryProbe");
        var origin = helper.absolutePos(new BlockPos(1, 12, 1));
        var spawn = new PositionRegion(origin.getX() + .5, origin.getY(), origin.getZ() + .5, 0, 0, 1);
        try (var match = new ObserverTestMatch(manager, level, spawn, List.of(player.getUUID()))) {
            player.teleportTo(level, spawn.x(), spawn.y(), spawn.z(), Set.of(), 0, 0, false);
            MapBoundaryController.enforce(manager.server, match.session, match.world);
            scenario.accept(match, player);
        } finally {
            level.getServer().getPlayerList().remove(player);
        }
    }

    private static CompiledMovementPlan plan(ObserverTestMatch match, ServerPlayer player) {
        var plan = match.manager.boundaries().collisionPlan(player);
        if (plan == null) throw new AssertionError("Participant has no installed boundary plan");
        return plan;
    }

    private static List<BoundaryVolume> volumes(ObserverTestMatch match, ServerPlayer player) {
        return plan(match, player).volumes().stream().map(volume -> volume.source()).toList();
    }

    // Places the body the given distance from the eastern map wall, measured by the shared solver.
    private static void placeAtGap(ServerPlayer player, CompiledMovementPlan plan, double gap) {
        var spawn = player.position();
        player.teleportTo(player.level(), spawn.x + MAP_RADIUS - 2, spawn.y, spawn.z, Set.of(), 0, 0, false);
        double travel = plan.slide(ServerBoundaryCollision.body(player.getBoundingBox()), new BoundaryVector(4, 0)).delta().x();
        player.teleportTo(player.level(), player.getX() + travel - gap, player.getY(), player.getZ(), Set.of(), 0, 0, false);
    }

    private static void acknowledgeTeleport(ServerPlayer player) {
        player.connection.teleport(player.getX(), player.getY(), player.getZ(), 0, 0);
        player.connection.handleAcceptTeleportPacket(new ServerboundAcceptTeleportationPacket(
            (int) field(player, "awaitingTeleport"), player.getX(), player.getY(), player.getZ(), 0, 0));
    }

    private static Object awaitingTeleport(ServerPlayer player) { return field(player, "awaitingPositionFromClient"); }

    private static Object field(ServerPlayer player, String name) {
        try {
            var field = net.minecraft.server.network.ServerGamePacketListenerImpl.class.getDeclaredField(name);
            field.setAccessible(true);
            return field.get(player.connection);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
    }
}
