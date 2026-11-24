package net.methanium.veiled.server;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import javax.imageio.ImageIO;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.methanium.veiled.client.boundary.BoundaryRenderFrame;
import net.methanium.veiled.client.boundary.BoundaryRenderer;
import net.methanium.veiled.client.boundary.ClientBoundaryState;
import net.methanium.veiled.client.photography.CapturePurpose;
import net.methanium.veiled.client.photography.ClientPhotographCapture;
import net.methanium.veiled.client.session.ClientSpatialState;
import net.methanium.veiled.map.cartography.model.MapPoint;
import net.methanium.veiled.map.model.geometry.PolygonArea;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.network.payload.photography.CameraCapturePayload;
import net.methanium.veiled.network.payload.spatial.BoundaryResyncPayload;
import net.methanium.veiled.position.boundary.BoundaryBox;
import net.methanium.veiled.position.boundary.BoundaryGeometryContract;
import net.methanium.veiled.position.boundary.CompiledMovementPlan;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

@SuppressWarnings("UnstableApiUsage")
public final class BoundaryClientGameTest implements FabricClientGameTest {
    @Override public void runTest(ClientGameTestContext test) {
        var match = new ObserverTestMatch[1];
        try (var world = test.worldBuilder().createServer(net.methanium.veiled.TestServerProperties.ephemeralPort()); var connection = world.connect()) {
            test.waitFor(client -> client.player != null && client.gui.screen() == null);
            var spawn = new Vec3[1];
            world.runOnServer(server -> {
                var player = server.getPlayerList().getPlayers().getFirst();
                spawn[0] = player.position();
                match[0] = new ObserverTestMatch(ServerRuntime.get(server), player.level(),
                    new PositionRegion(spawn[0].x, spawn[0].y, spawn[0].z, 0, 0, 1), List.of(player.getUUID()),
                    pagedPolygon(spawn[0]));
            });
            try {
                test.waitFor(client -> plan(client) != null);
                test.runOnClient(client -> {
                    var plan = plan(client);
                    if (!plan.contract().equals(BoundaryGeometryContract.V2) || plan.volumes().getFirst().contour().size() != 804)
                        throw new AssertionError("The client must adopt the V2 polygon received across multiple geometry pages");
                });
                if (System.getenv("VEILED_CAPTURE_BOUNDARY") != null) captureBoundaryApproach(test, world, spawn[0]);
                predictsKnownContactLocally(test, world, spawn[0]);
                associatesImmutableFrames(test);
                ordersPhotographCaptureByExtraction(test);
                var options = test.computeOnClient(client -> new Object[] {client.options.improvedTransparency().get(),
                    client.options.cloudStatus().get()});
                try {
                    keepsTheCenterClear(test, false);
                    keepsTheCenterClear(test, true);
                } finally {
                    test.runOnClient(client -> {
                        client.options.improvedTransparency().set((Boolean) options[0]);
                        client.options.cloudStatus().set((CloudStatus) options[1]);
                    });
                }
                test.runOnClient(client -> {
                    ClientBoundaryState.clear();
                    if (extract(client) != null) throw new AssertionError("A cleared context restored cached boundary geometry");
                });
            } finally {
                world.runOnServer(server -> { if (match[0] != null) match[0].close(); });
            }
        }
    }

    private static PolygonArea pagedPolygon(Vec3 spawn) {
        var points = new ArrayList<MapPoint>();
        points.add(new MapPoint(spawn.x - 34, spawn.z - 32));
        points.add(new MapPoint(spawn.x + 32, spawn.z - 32));
        points.add(new MapPoint(spawn.x + 32, spawn.z + 32));
        for (int tooth = 0; tooth < 200; tooth++) {
            double x = spawn.x - 8 - tooth * .125;
            points.add(new MapPoint(x, spawn.z + 32));
            points.add(new MapPoint(x, spawn.z + 24));
            points.add(new MapPoint(x - .0625, spawn.z + 24));
            points.add(new MapPoint(x - .0625, spawn.z + 32));
        }
        points.add(new MapPoint(spawn.x - 34, spawn.z + 32));
        return new PolygonArea(points);
    }

    private static void captureBoundaryApproach(ClientGameTestContext test, TestServerContext world, Vec3 spawn) {
        positionForBoundary(test, world, spawn.add(26, 0, 0), 25);
        test.waitFor(client -> client.levelRenderer.hasRenderedAllSections());
        for (int frame = 0; frame < 30; frame++) {
            if (frame >= 5 && frame < 25)
                test.runOnClient(client -> client.player.move(MoverType.SELF, new Vec3(.35, 0, 0)));
            test.waitTick();
            test.takeScreenshot("boundary-v2-approach-%03d".formatted(frame));
        }
    }

    // The client resolves contact with the accepted plan before the server sees the movement, and the server agrees.
    private static void predictsKnownContactLocally(ClientGameTestContext test, TestServerContext world, Vec3 spawn) {
        positionForBoundary(test, world, spawn.add(30, 0, 0), 0);
        test.waitTicks(5);
        var predicted = test.computeOnClient(client -> {
            var player = client.player;
            var plan = plan(client);
            player.move(MoverType.SELF, new Vec3(3, 0, 0));
            if (!plan.contains(body(player.getBoundingBox())) || !player.horizontalCollision || player.getX() < spawn.x + 31.5)
                throw new AssertionError("Walking into a known wall must stop at it locally, reached " + (player.getX() - spawn.x));
            double z = player.getZ();
            player.move(MoverType.SELF, new Vec3(0.5, 0, 0.5));
            if (player.getZ() - z < 0.3 || !plan.contains(body(player.getBoundingBox())))
                throw new AssertionError("Diagonal movement must slide along the wall locally");
            return player.position();
        });
        test.waitTicks(10);
        world.runOnServer(server -> {
            var player = server.getPlayerList().getPlayers().getFirst();
            if (player.position().distanceTo(predicted) > 1.0e-3)
                throw new AssertionError("The server must accept the locally predicted pose without correction");
        });
    }

    private static void positionForBoundary(ClientGameTestContext test, TestServerContext world, Vec3 target, float pitch) {
        world.runOnServer(server -> {
            var player = server.getPlayerList().getPlayers().getFirst();
            player.setGameMode(GameType.ADVENTURE);
            player.teleportTo(player.level(), target.x, target.y, target.z, Set.of(), -90, pitch, false);
        });
        test.waitFor(client -> Math.abs(client.player.getX() - target.x) < 1.0e-6 && !client.player.isSpectator());
    }

    private static boolean hasBoundaryFrame(Minecraft client) {
        var boundary = frame(client);
        return boundary != null && boundary.drawBoundary();
    }

    private static void associatesImmutableFrames(ClientGameTestContext test) {
        test.waitFor(BoundaryClientGameTest::hasBoundaryFrame);
        test.runOnClient(client -> {
            var frame = frame(client);
            var installed = ClientBoundaryState.installed().orElseThrow().update();
            if (!frame.contextId().equals(installed.contextId()) || frame.boundaryRevision() != installed.boundaryRevision()
                    || frame.connectionEpoch() != ClientSpatialState.connectionEpoch())
                throw new AssertionError("The frame must name the accepted boundary it was extracted from");
            if (frame.viewportWidth() != client.getWindow().getWidth() || frame.viewportHeight() != client.getWindow().getHeight())
                throw new AssertionError("The mask must use the physical render target viewport");
        });
    }

    // A photograph omits guidance only in the view classified for it; a later request waits for the next extraction.
    private static void ordersPhotographCaptureByExtraction(ClientGameTestContext test) {
        test.runOnClient(client -> {
            var before = new CameraCapturePayload(UUID.randomUUID(), UUID.randomUUID(), 35, false);
            queueShutter(before);
            var frame = extract(client);
            if (purpose(client).photograph() != before || frame.drawBoundary())
                throw new AssertionError("A request queued before extraction must classify that view and omit guidance");

            extract(client);
            if (purpose(client).photograph() != null) throw new AssertionError("A claimed request must not classify a second view");
            var after = new CameraCapturePayload(UUID.randomUUID(), UUID.randomUUID(), 35, false);
            queueShutter(after);
            if (purpose(client).photograph() != null || !frame(client).drawBoundary())
                throw new AssertionError("An already extracted view must keep its capture policy");
            extract(client);
            if (purpose(client).photograph() != after || frame(client).drawBoundary())
                throw new AssertionError("A request arriving after extraction must classify the next view");
            ClientPhotographCapture.clearPending();
        });
        test.waitTicks(2);
    }

    // Guidance is peripheral: its center stays exactly clear in both transparency paths, and its edges show the wall.
    private static void keepsTheCenterClear(ClientGameTestContext test, boolean improvedTransparency) {
        test.runOnClient(client -> {
            client.options.improvedTransparency().set(improvedTransparency);
            client.options.cloudStatus().set(CloudStatus.OFF);
            client.player.setYRot(-90);
            // Nearby ground fills the center; the far horizon moves while distant sections load.
            client.player.setXRot(35);
        });
        // Changing the transparency mode rebuilds every section before the comparison is meaningful.
        test.waitTicks(40);
        test.waitFor(client -> client.levelRenderer.hasRenderedAllSections());
        test.waitTicks(2);
        var mode = improvedTransparency ? "improved" : "classic";
        var guided = read(test.takeScreenshot("boundary_" + mode));
        var installed = test.computeOnClient(client -> ClientBoundaryState.installed().orElseThrow().update());
        test.runOnClient(client -> ClientBoundaryState.clear());
        test.waitTicks(2);
        test.waitFor(client -> client.levelRenderer.hasRenderedAllSections());
        var clear = read(test.takeScreenshot("boundary_" + mode + "_cleared"));
        test.runOnClient(client -> ClientPlayNetworking.send(new BoundaryResyncPayload(
            installed.contextId().value(), installed.contextSequence())));
        test.waitFor(BoundaryClientGameTest::hasBoundaryFrame);
        int width = guided.getWidth(), height = guided.getHeight();
        if (difference(guided, clear, width * 45 / 100, width * 55 / 100, height * 45 / 100, height * 55 / 100) > 6)
            throw new AssertionError("The screen center must stay clear of guidance with " + mode + " transparency");
        if (difference(guided, clear, width * 2 / 100, width * 6 / 100, height * 40 / 100, height * 60 / 100) < 24)
            throw new AssertionError("The screen edge must show the touched wall with " + mode + " transparency");
    }

    // The fixture has no participant match view, so the request enters the shutter queue directly.
    @SuppressWarnings("unchecked")
    private static void queueShutter(CameraCapturePayload request) {
        try {
            var field = ClientPhotographCapture.class.getDeclaredField("WAITING_FOR_FRAME");
            field.setAccessible(true);
            var waiting = (java.util.Map<UUID, CameraCapturePayload>) field.get(null);
            synchronized (waiting) { waiting.put(request.requestId(), request); }
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
    }

    private static int difference(BufferedImage left, BufferedImage right, int minX, int maxX, int minY, int maxY) {
        int largest = 0;
        for (int y = minY; y < maxY; y++) for (int x = minX; x < maxX; x++) {
            int a = left.getRGB(x, y), b = right.getRGB(x, y);
            for (int shift = 0; shift < 24; shift += 8) largest = Math.max(largest, Math.abs((a >> shift & 255) - (b >> shift & 255)));
        }
        return largest;
    }

    private static BufferedImage read(Path screenshot) {
        try {
            return ImageIO.read(screenshot.toFile());
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    private static BoundaryRenderFrame extract(Minecraft client) {
        client.gameRenderer.extract(DeltaTracker.ONE, true);
        return frame(client);
    }

    private static BoundaryRenderFrame frame(Minecraft client) {
        return BoundaryRenderer.frame(client.gameRenderer.gameRenderState().levelRenderState);
    }

    private static CapturePurpose purpose(Minecraft client) {
        return CapturePurpose.of(client.gameRenderer.gameRenderState().levelRenderState);
    }

    private static CompiledMovementPlan plan(Minecraft client) {
        var plan = ClientBoundaryState.collisionPlan(ClientSpatialState.context(), client.level.dimension().identifier().toString());
        return plan == null || plan.volumes().isEmpty() ? null : plan;
    }

    private static BoundaryBox body(AABB box) {
        return new BoundaryBox(box.minX, box.minZ, box.maxX, box.maxZ);
    }
}
