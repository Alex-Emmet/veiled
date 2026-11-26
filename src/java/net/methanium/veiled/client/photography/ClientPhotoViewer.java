package net.methanium.veiled.client.photography;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.methanium.veiled.client.session.ClientGameState;
import net.methanium.veiled.client.session.ClientSpatialState;
import net.methanium.veiled.client.diagnostics.ClientDiagnostics;
import net.methanium.veiled.client.screen.PhotographScreen;
import net.methanium.veiled.debug.client.DiagnosticFailurePoint;
import net.methanium.veiled.network.payload.photography.PhotographViewPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class ClientPhotoViewer {
    private static final ThreadPoolExecutor worker = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(1), Thread.ofPlatform().daemon().name("veiled-photo-decode-", 0).factory());
    private static final AtomicReference<Runnable> completion = new AtomicReference<>();
    private static volatile long sequence;
    private ClientPhotoViewer() {}

    public static void register() {
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            var result = completion.getAndSet(null);
            if (result != null) result.run();
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            sequence++;
            worker.getQueue().clear();
            completion.set(null);
        });
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
            sequence++;
            worker.shutdownNow();
            completion.set(null);
        });
    }

    public static void open(Minecraft client, PhotographViewPayload payload) {
        var connection = client.getConnection();
        long epoch = ClientSpatialState.connectionEpoch();
        long spatialSequence = ClientSpatialState.sequence();
        long request = ++sequence;
        completion.set(null);
        Screen loading = new Screen(Component.translatable("screen.veiled.photograph.title")) {
            @Override public boolean isPauseScreen() { return false; }
        };
        client.gui.setScreen(loading);
        byte[] jpeg = payload.jpeg();
        worker.getQueue().clear();
        try {
            worker.execute(() -> {
                if (request != sequence) return;
                PhotoDecoder.Pixels pixels = null;
                Throwable failure = null;
                try { pixels = PhotoDecoder.decode(jpeg); } catch (Exception error) { failure = error; }
                var result = pixels;
                var error = failure;
                if (request != sequence) return;
                completion.set(() -> {
                    var view = ClientGameState.view();
                    if (request != sequence || client.getConnection() != connection || client.gui.screen() != loading) return;
                    if (epoch != ClientSpatialState.connectionEpoch() || spatialSequence != ClientSpatialState.sequence()) {
                        client.gui.setScreen(null); return;
                    }
                    if (view == null || !view.matchId().equals(payload.matchId())) { client.gui.setScreen(null); return; }
                    PhotographScreen screen = null;
                    try {
                        if (error != null) throw new IllegalStateException("Photograph decode failed", error);
                        screen = new PhotographScreen(payload, result);
                        client.gui.setScreen(screen);
                    } catch (RuntimeException problem) {
                        if (screen != null) screen.removed();
                        client.gui.setScreen(null);
                        ClientDiagnostics.error(DiagnosticFailurePoint.PHOTO_VIEWER, problem);
                        net.methanium.veiled.client.photography.ClientPhotographCapture.viewClientMessage("message.veiled.photograph.view_failed");
                    }
                });
            });
        } catch (RejectedExecutionException failure) {
            client.gui.setScreen(null);
            ClientDiagnostics.error(DiagnosticFailurePoint.PHOTO_VIEWER, failure);
            net.methanium.veiled.client.photography.ClientPhotographCapture.viewClientMessage("message.veiled.photograph.view_failed");
        }
    }
}
