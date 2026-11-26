package net.methanium.veiled.client.photography;

import com.mojang.blaze3d.platform.NativeImage;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.spi.IIORegistry;
import javax.imageio.spi.ImageReaderSpi;
import javax.imageio.stream.ImageInputStream;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;
import net.methanium.veiled.client.diagnostics.ClientDiagnostics;
import net.methanium.veiled.client.screen.PhotographScreen;
import net.methanium.veiled.client.session.ClientGameState;
import net.methanium.veiled.client.session.ClientSpatialState;
import net.methanium.veiled.client.setup.ClientBookReferenceState;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;
import net.methanium.veiled.game.mechanics.meeting.MeetingState;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.item.VeiledItems;
import net.methanium.veiled.network.payload.photography.CameraCapturePayload;
import net.methanium.veiled.network.payload.photography.CameraExposurePayload;
import net.methanium.veiled.network.payload.photography.OpenCameraPayload;
import net.methanium.veiled.network.payload.photography.PhotographOutcome;
import net.methanium.veiled.network.payload.photography.PhotographResultPayload;
import net.methanium.veiled.network.payload.photography.PhotographViewPayload;
import net.methanium.veiled.network.view.gameplay.PlayerGameView;
import net.methanium.veiled.network.view.gameplay.participant.NominationView;
import net.methanium.veiled.network.view.gameplay.participant.PrivateVoteView;
import net.methanium.veiled.network.view.gameplay.publicview.MeetingPublicView;
import net.methanium.veiled.network.view.gameplay.publicview.TableLayoutView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;

@SuppressWarnings("UnstableApiUsage")
public final class PhotographOwnershipClientGameTest implements FabricClientGameTest {
    @Override public void runTest(ClientGameTestContext context) {
        try {
            runOwnershipChecks(context);
        } catch (Exception failure) {
            throw new AssertionError("Photograph ownership check failed", failure);
        }
    }

    private static void runOwnershipChecks(ClientGameTestContext context) throws Exception {
        var encoder = encoder();
        var match = UUID.randomUUID();
        var disconnectedPhoto = exposure(match);
        var pausedEncoder = new Gate();
        try {
            TestWorldSave save;
            ClientPacketListener original;
            try (var world = context.worldBuilder().create()) {
                save = world.getWorldSave();
                original = installView(context, match);
                latePreparedFrameCannotReturn(context, match);
                lateEncodedBufferCannotSubmit(context, match);
                rejectedEncoderReturnsPixels(context, match);
                viewerReplacementOwnsTexture(context, match);

                encoder.execute(pausedEncoder::block);
                pausedEncoder.awaitEntry();
                context.runOnClient(client -> grantFrame(client, disconnectedPhoto));
                if (encoder.getQueue().size() != 1) throw new AssertionError("Encoder did not accept the old connection's frame");
            }

            try (var world = save.open()) {
                if (installView(context, match) == original) throw new AssertionError("Reconnect reused the old connection");
                if (reservedPixels() == 0) throw new AssertionError("Reconnect released pixels while an encoder still owned them");
                pausedEncoder.close();
                awaitWorker(encoder);
                context.waitTick();
                context.runOnClient(client -> assertRetired(disconnectedPhoto));
                if (reservedPixels() != 0) throw new AssertionError("Reconnect retained cancelled photo pixels");
            }
        } finally {
            pausedEncoder.close();
        }
    }

    private static ClientPacketListener installView(ClientGameTestContext context, UUID match) {
        context.waitFor(client -> client.player != null && client.getConnection() != null
            && ClientBookReferenceState.view() != null && client.gui.screen() == null);
        return context.computeOnClient(client -> {
            var reference = ClientBookReferenceState.view();
            ClientGameState.update(new PlayerGameView(match, client.player.getUUID(), MatchPhase.FREE_DAY,
                1, 100, reference.roles().getFirst(), List.of(), true, false, 1,
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), reference.baseRoster(), null,
                new NominationView(false, 0, TargetSpec.none(), List.of()), new TableLayoutView(1, 0),
                new MeetingPublicView(MeetingState.DISCUSSION, null, List.of(), 0, 0), PrivateVoteView.inactive(), null));
            return client.getConnection();
        });
    }

    private static void latePreparedFrameCannotReturn(ClientGameTestContext context, UUID match) throws Exception {
        var exposure = exposure(match);
        var previous = context.computeOnClient(client -> {
            var held = client.player.getMainHandItem();
            var stack = new ItemStack(VeiledItems.CAMERA);
            stack.set(VeiledItems.ITEM_INSTANCE, exposure.cameraId().toString());
            client.player.setItemInHand(InteractionHand.MAIN_HAND, stack);
            client.player.startUsingItem(InteractionHand.MAIN_HAND);
            return held;
        });
        try {
            var request = context.computeOnClient(client -> {
                CameraViewfinderState.configure(new OpenCameraPayload(match, exposure.cameraId(), 35, 100, 50, false, 10, true, true));
                if (!CameraViewfinderState.shutter(client)) throw new AssertionError("Camera could not reserve a shutter");
                var shutter = ClientPhotographCapture.claimForExtraction();
                if (shutter == null || !shutter.owner().current(client))
                    throw new AssertionError("Extraction did not claim the current shutter");
                var method = ClientPhotographCapture.class.getDeclaredMethod("prepareFrame", CameraCapturePayload.class,
                    ClientPhotographCapture.FrameOwner.class, ClientDiagnostics.WorkToken.class,
                    CameraFramePreparer.Lease.class, NativeImage.class);
                method.setAccessible(true);
                var lease = CameraFramePreparer.tryReserve(32, 32, 4);
                if (lease == null) throw new AssertionError("Could not reserve fixture readback");
                var source = new NativeImage(32, 32, true);
                encoder().submit(() -> {
                    method.invoke(null, shutter.request(), shutter.owner(), null, lease, source);
                    return null;
                }).get(10, TimeUnit.SECONDS);
                if (reservedPixels() == 0) throw new AssertionError("Frame preparation did not reach its client-thread handoff");
                ClientPhotographCapture.clearPending();
                if (reservedPixels() == 0) throw new AssertionError("Clearing a frame released its deferred completion's pixels");
                return shutter.request().requestId();
            });
            context.waitTick();
            context.runOnClient(client -> {
                if (!CameraViewfinderState.isPending(request))
                    throw new AssertionError("Shutter changed before the prepared frame returned");
                if (!frames().isEmpty() || reservedPixels() != 0) throw new AssertionError("Cleared frame returned after preparation");
            });
        } finally {
            context.runOnClient(client -> {
                client.player.stopUsingItem();
                client.player.setItemInHand(InteractionHand.MAIN_HAND, previous);
                CameraViewfinderState.clear();
            });
        }
    }

    private static void lateEncodedBufferCannotSubmit(ClientGameTestContext context, UUID match) throws Exception {
        var exposure = exposure(match);
        var buffers = (Semaphore) field(ClientPhotographCapture.class, "ENCODED_COMPLETIONS").get(null);
        int available = buffers.availablePermits();
        context.runOnClient(client -> {
            grantFrame(client, exposure);
            awaitWorker(encoder());
            if (buffers.availablePermits() != available - 1) throw new AssertionError("Encoder did not queue an upload completion");
            ClientPhotographCapture.clearPending();
            if (buffers.availablePermits() != available - 1) throw new AssertionError("Clearing released a deferred encoded buffer");
        });
        context.waitTick();
        context.runOnClient(client -> assertRetired(exposure));
        if (buffers.availablePermits() != available || reservedPixels() != 0)
            throw new AssertionError("Clearing a late upload retained its buffer or pixels");
    }

    private static void rejectedEncoderReturnsPixels(ClientGameTestContext context, UUID match) throws Exception {
        var exposure = exposure(match);
        var encoder = encoder();
        Future<?> tail;
        try (var paused = new Gate()) {
            encoder.execute(paused::block);
            paused.awaitEntry();
            encoder.execute(() -> {});
            tail = encoder.submit(() -> {});
            context.runOnClient(client -> {
                grantFrame(client, exposure);
                if (reservedPixels() != 0 || !frames().isEmpty()) throw new AssertionError("Rejected encoder retained its frame");
                if (ClientCaptureOperations.receive(rejected(exposure)) != ClientCaptureOperations.Receipt.TERMINAL_FIRST)
                    throw new AssertionError("Rejected encoder did not register the exposure cancellation");
            });
        }
        tail.get(10, TimeUnit.SECONDS);
    }

    private static void viewerReplacementOwnsTexture(ClientGameTestContext context, UUID match) throws Exception {
        var output = new ByteArrayOutputStream();
        var image = new BufferedImage(CameraFramePreparer.WIDTH, CameraFramePreparer.HEIGHT, BufferedImage.TYPE_INT_RGB);
        if (!ImageIO.write(image, "JPEG", output)) throw new IOException("JPEG writer unavailable for viewer fixture");
        var first = new Gate();
        var second = new Gate();
        var probe = new DecodeProbe(first, second);
        var registry = context.computeOnClient(client -> {
            var codecs = IIORegistry.getDefaultInstance();
            var ordered = new ArrayList<ImageReaderSpi>();
            codecs.getServiceProviders(ImageReaderSpi.class, true).forEachRemaining(ordered::add);
            codecs.registerServiceProvider(probe, ImageReaderSpi.class);
            ordered.forEach(provider -> codecs.setOrdering(ImageReaderSpi.class, probe, provider));
            return codecs;
        });

        var textures = (Semaphore) field(PhotographScreen.class, "residentTextures").get(null);
        int available = textures.availablePermits();
        try (first; second) {
            context.runOnClient(client -> ClientPhotoViewer.open(client,
                new PhotographViewPayload(match, UUID.randomUUID(), new byte[]{1})));
            first.awaitEntry();
            var replacement = context.computeOnClient(client -> {
                var previous = client.gui.screen();
                ClientPhotoViewer.open(client, new PhotographViewPayload(match, UUID.randomUUID(), output.toByteArray()));
                if (client.gui.screen() == previous) throw new AssertionError("Viewer replacement did not acquire the screen");
                return client.gui.screen();
            });
            first.close();
            second.awaitEntry();
            context.waitTick();
            context.runOnClient(client -> {
                if (client.gui.screen() != replacement || textures.availablePermits() != available)
                    throw new AssertionError("Superseded decode published or displaced the replacement screen");
            });

            second.close();
            context.waitForScreen(PhotographScreen.class);
            context.runOnClient(client -> {
                if (textures.availablePermits() != available - 1)
                    throw new AssertionError("Replacement did not own exactly one texture");
                client.gui.screen().onClose();
            });
            context.waitFor(client -> textures.availablePermits() == available);
        } finally {
            context.runOnClient(client -> registry.deregisterServiceProvider(probe, ImageReaderSpi.class));
        }
    }

    private static CameraExposurePayload exposure(UUID match) {
        return new CameraExposurePayload(match, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), 50);
    }

    private static void grantFrame(Minecraft client, CameraExposurePayload exposure) throws Exception {
        var request = new CameraCapturePayload(exposure.matchId(), exposure.requestId(), exposure.cameraId(), 50, false);
        long generation = field(ClientPhotographCapture.class, "captureGeneration").getLong(null);
        var owner = new ClientPhotographCapture.FrameOwner(generation, client.getConnection(),
            ClientSpatialState.connectionEpoch(), ClientSpatialState.sequence());
        var type = Class.forName(ClientPhotographCapture.class.getName() + "$CapturedFrame");
        var constructor = type.getDeclaredConstructors()[0];
        constructor.setAccessible(true);
        var lease = CameraFramePreparer.tryReserveOutput();
        if (lease == null) throw new AssertionError("Could not reserve fixture pixels");
        try {
            frames().put(request.requestId(), constructor.newInstance(request,
                new int[CameraFramePreparer.WIDTH * CameraFramePreparer.HEIGHT], null, owner, lease));
        } catch (Exception failure) {
            lease.close();
            throw failure;
        }
        ClientPhotographCapture.exposureGranted(exposure);
    }

    private static PhotographResultPayload rejected(CameraExposurePayload exposure) {
        return new PhotographResultPayload(exposure.matchId(), exposure.exposureId(), PhotographOutcome.REJECTED, "");
    }

    private static void assertRetired(CameraExposurePayload exposure) {
        if (ClientCaptureOperations.receive(rejected(exposure)) != ClientCaptureOperations.Receipt.IGNORED)
            throw new AssertionError("Stale encoder registered an operation on the client");
    }

    private static void awaitWorker(ThreadPoolExecutor worker) throws Exception {
        worker.submit(() -> {}).get(10, TimeUnit.SECONDS);
    }

    private static ThreadPoolExecutor encoder() throws ReflectiveOperationException {
        return (ThreadPoolExecutor) field(ClientPhotographCapture.class, "ENCODER").get(null);
    }

    private static long reservedPixels() throws ReflectiveOperationException {
        return ((AtomicLong) field(CameraFramePreparer.class, "reserved").get(null)).get();
    }

    @SuppressWarnings("unchecked")
    private static Map<UUID, Object> frames() throws ReflectiveOperationException {
        return (Map<UUID, Object>) field(ClientPhotographCapture.class, "FRAMES").get(null);
    }

    private static Field field(Class<?> owner, String name) throws ReflectiveOperationException {
        var field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static final class Gate implements AutoCloseable {
        private final CountDownLatch entered = new CountDownLatch(1);
        private final CountDownLatch released = new CountDownLatch(1);

        void awaitEntry() throws InterruptedException {
            if (!entered.await(10, TimeUnit.SECONDS)) throw new AssertionError("Photograph worker did not enter its gate");
        }

        void block() {
            entered.countDown();
            try {
                if (!released.await(60, TimeUnit.SECONDS)) throw new AssertionError("Photograph worker gate timed out");
            } catch (InterruptedException failure) {
                Thread.currentThread().interrupt();
                throw new AssertionError("Photograph worker gate interrupted", failure);
            }
        }

        @Override public void close() { released.countDown(); }
    }

    private static final class DecodeProbe extends ImageReaderSpi {
        private final Gate first;
        private final Gate second;
        private int visits;

        DecodeProbe(Gate first, Gate second) {
            super("Veiled", "1", new String[]{"VeiledTest"}, null, null, DecodeProbe.class.getName(),
                new Class<?>[]{ImageInputStream.class}, null, false, null, null, null, null,
                false, null, null, null, null);
            this.first = first;
            this.second = second;
        }

        @Override public boolean canDecodeInput(Object source) {
            if (Thread.currentThread().getName().startsWith("veiled-photo-decode-")) {
                if (visits++ == 0) first.block();
                else second.block();
            }
            return false;
        }

        @Override public ImageReader createReaderInstance(Object extension) { throw new UnsupportedOperationException(); }

        @Override public String getDescription(Locale locale) { return "Photograph decode test gate"; }
    }
}
