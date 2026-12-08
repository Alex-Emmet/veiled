package net.methanium.veiled.server;

import net.methanium.veiled.game.items.item.model.*;

import net.methanium.veiled.game.session.state.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.io.ByteArrayOutputStream;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.methanium.veiled.client.photography.ClientCaptureOperations;
import net.methanium.veiled.game.items.item.model.ItemKind;
import net.methanium.veiled.game.items.item.model.ItemLocation;
import net.methanium.veiled.game.items.item.transaction.ItemRequestIds;
import net.methanium.veiled.game.items.photography.CameraState;
import net.methanium.veiled.game.items.photography.CaptureContext;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.items.photography.ExposureStatus;
import net.methanium.veiled.game.items.photography.FilmState;
import net.methanium.veiled.game.items.photography.LensState;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.network.payload.photography.UploadPhotographPayload;
import net.minecraft.server.level.ServerPlayer;

@SuppressWarnings("UnstableApiUsage")
public final class ExposureRecoveryClientGameTest implements FabricClientGameTest {
    @Override public void runTest(ClientGameTestContext context) {
        var match = new ObserverTestMatch[1];
        var camera = new UUID[1];
        var film = new UUID[1];
        var exposure = new UUID[1];
        try (var world = context.worldBuilder().createServer(net.methanium.veiled.TestServerProperties.ephemeralPort());
                var connection = world.connect()) {
            context.waitFor(client -> client.player != null && client.gui.screen() == null);
            world.runOnServer(server -> {
                var player = server.getPlayerList().getPlayers().getFirst();
                match[0] = new ObserverTestMatch(ServerRuntime.get(server), player.level(),
                    new PositionRegion(player.getX(), player.getY(), player.getZ(), 0, 0, 1), List.of(player.getUUID()));
                var items = match[0].session.items();
                camera[0] = items.create(ItemKind.CAMERA, new ItemLocation.Held(player.getUUID(), 0), 0, 0).id();
                var lens = items.create(ItemKind.LENS, new ItemLocation.Contained(camera[0], 0), 0, 0);
                film[0] = items.create(ItemKind.FILM_COLOR, new ItemLocation.Contained(camera[0], 1), 0, 0).id();
                var photography = match[0].session.photography();
                photography.registerCamera(new CameraState(camera[0], 35));
                photography.installLens(camera[0], lens.id(), new LensState(28, 50));
                photography.installFilm(camera[0], film[0], FilmState.Type.COLOR);
                player.getInventory().setItem(0, new net.methanium.veiled.server.item.ItemStackAdapter()
                    .create(items.require(camera[0])));
                var session = match[0].session;
                exposure[0] = session.itemOperations().beginExposure(player.getUUID(), ItemRequestIds.create(), camera[0], 35,
                    false, () -> captureContext(player, session)).exposureId();
            });
            try {
                UUID matchId = match[0].session.matchId().value();
                context.runOnClient(client -> {
                    ClientCaptureOperations.cancel(matchId, exposure[0]);
                    if (!pending(exposure[0])) throw new AssertionError("Cancellation released pending state before acknowledgement");
                });
                context.waitFor(client -> !pending(exposure[0]));
                world.runOnServer(server -> {
                    var photography = match[0].session.photography();
                    if (photography.exposure(exposure[0]).status() != ExposureStatus.CANCELLED
                            || photography.filmState(film[0]).remainingExposures() != 20) {
                        throw new AssertionError("Acknowledged cancellation did not preserve film and cancel the reservation");
                    }
                    var player = server.getPlayerList().getPlayers().getFirst();
                    exposure[0] = photography.beginExposure(player.getUUID(), camera[0], 35, false,
                        captureContext(player, match[0].session)).exposureId();
                });
                var bytes = new ByteArrayOutputStream();
                try {
                    ImageIO.write(new BufferedImage(640, 360, BufferedImage.TYPE_INT_RGB), "jpg", bytes);
                } catch (java.io.IOException failure) { throw new AssertionError(failure); }
                context.runOnClient(client -> {
                    ClientCaptureOperations.submitted(new UploadPhotographPayload(matchId, exposure[0], bytes.toByteArray()));
                    // Keep acknowledgements queued while advancing only the recovery clock.
                    try {
                        var tick = ClientCaptureOperations.class.getDeclaredMethod("tick", net.minecraft.client.Minecraft.class);
                        tick.setAccessible(true);
                        for (int count = 0; count < 1000; count++) tick.invoke(null, client);
                        var operation = operations().get(exposure[0]);
                        if (operation == null) throw new AssertionError("Retry exhaustion discarded an unacknowledged exposure");
                        var retries = operation.getClass().getDeclaredField("uploadRetries");
                        retries.setAccessible(true);
                        if (retries.getInt(operation) != 20) throw new AssertionError("Upload attempts were not bounded");
                        var retainedImage = operation.getClass().getDeclaredField("payload");
                        retainedImage.setAccessible(true);
                        if (retainedImage.get(operation) == null) throw new AssertionError("Retry exhaustion discarded the image");
                    } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
                });
                context.waitFor(client -> !pending(exposure[0]));
                world.runOnServer(server -> {
                    if (match[0].session.photography().exposure(exposure[0]).status() != ExposureStatus.COMMITTED) {
                        throw new AssertionError("An uploaded image did not commit before its terminal acknowledgement");
                    }
                });
                context.runOnClient(client -> ClientCaptureOperations.cancel(matchId, exposure[0]));
                context.waitFor(client -> !pending(exposure[0]));
                world.runOnServer(server -> {
                    var photography = match[0].session.photography();
                    if (photography.exposure(exposure[0]).status() != ExposureStatus.COMMITTED
                            || photography.filmState(film[0]).remainingExposures() != 19) {
                        throw new AssertionError("Cancellation of a committed exposure must report it without consuming film again");
                    }
                });
                UUID unknown = UUID.randomUUID();
                context.runOnClient(client -> {
                    ClientCaptureOperations.cancel(matchId, unknown);
                    if (!pending(unknown)) throw new AssertionError("Unknown exposure was rejected before server confirmation");
                });
                context.waitFor(client -> !pending(unknown));
            } finally {
                context.runOnClient(client -> ClientCaptureOperations.clear());
                world.runOnServer(server -> { if (match[0] != null) match[0].close(); });
            }
        }
    }

    private static CaptureContext captureContext(ServerPlayer player, GameSession session) {
        return new CaptureContext(session.currentTick(), session.phase(), player.level().dimension().identifier().toString(),
            player.getX(), player.getY(), player.getZ(), player.getYRot(), player.getXRot(), null);
    }

    private static boolean pending(UUID exposureId) {
        return operations().containsKey(exposureId);
    }

    private static Map<?, ?> operations() {
        try {
            var field = ClientCaptureOperations.class.getDeclaredField("OPERATIONS");
            field.setAccessible(true);
            return (Map<?, ?>) field.get(null);
        } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
    }
}
