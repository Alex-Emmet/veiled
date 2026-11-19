package net.methanium.veiled.client.discord;

import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import fun.crashsystem.jdrpc.DiscordIPC;
import fun.crashsystem.jdrpc.DiscordIPCConfig;
import fun.crashsystem.jdrpc.activity.Activity;
import fun.crashsystem.jdrpc.activity.ActivityType;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.network.view.gameplay.PlayerGameView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;

public final class VeiledDiscordPresence {
    private static ScheduledExecutorService executor;
    private static volatile PresenceSnapshot desired = PresenceFormatter.menu();
    private static volatile boolean stopping;

    // Client-thread state. Only the formatted snapshot crosses into the IPC worker.
    private static boolean connectedToVeiled;
    private static int waitingPlayers;
    private static UUID activeMatch;
    private static LastMatchPresence lastMatch;

    // IPC-worker state.
    private static DiscordIPC discord;
    private static PresenceSnapshot published;
    private static long nextAttempt;
    private static long retrySeconds = 5;

    private VeiledDiscordPresence() {}

    public static void initialize() {
        executor = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "Veiled-Discord");
            thread.setDaemon(true);
            return thread;
        });
        executor.scheduleWithFixedDelay(VeiledDiscordPresence::publish, 0, 1, TimeUnit.SECONDS);
    }

    public static void onClientTick(Minecraft client) {
        if (connectedToVeiled) return;
        desired = client.level == null || client.gui.screen() instanceof TitleScreen ? PresenceFormatter.menu() : null;
    }

    public static void onLobbyCount(int count) {
        connectedToVeiled = true;
        waitingPlayers = Math.max(0, count);
        if (activeMatch == null) desired = PresenceFormatter.lobby(waitingPlayers, lastMatch);
    }

    public static void onGameView(PlayerGameView view) {
        connectedToVeiled = true;
        if (!view.matchId().equals(activeMatch)) lastMatch = null;
        activeMatch = view.matchId();
        if (view.result() != null) {
            lastMatch = PresenceFormatter.result(view);
            desired = PresenceFormatter.lobby(waitingPlayers, lastMatch);
        } else {
            desired = PresenceFormatter.game(view);
        }
    }

    public static void onSessionEnded(UUID matchId) {
        if (!matchId.equals(activeMatch)) return;
        activeMatch = null;
        desired = PresenceFormatter.lobby(waitingPlayers, lastMatch);
    }

    public static void onDisconnect() {
        connectedToVeiled = false;
        waitingPlayers = 0;
        activeMatch = null;
        lastMatch = null;
        desired = PresenceFormatter.menu();
    }

    private static void publish() {
        if (stopping || System.nanoTime() < nextAttempt) return;
        try {
            if (discord == null) {
                discord = DiscordIPC.create(DiscordIPCConfig.builder()
                    .clientId(1562612559297646663L).reconnect(false).build());
            }
            if (!discord.isConnected()) {
                published = null;
                discord.connect();
            }
            PresenceSnapshot snapshot = desired;
            if (!Objects.equals(snapshot, published)) {
                if (snapshot == null) discord.clearActivity();
                else discord.setActivity(new Activity.Builder()
                    .setType(ActivityType.PLAYING)
                    .setDetails(snapshot.details())
                    .setState(snapshot.state())
                    .setLargeImage(snapshot.imageKey(), "Veiled")
                    .addButton("Get the game", "https://methanium.net")
                    .build());
                published = snapshot;
                // Coalesce rapid game updates and stay below Discord's activity rate limit.
                nextAttempt = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            }
            retrySeconds = 5;
        } catch (Exception failure) {
            Veiled.LOGGER.debug("Discord presence unavailable; retrying in {} seconds", retrySeconds, failure);
            closeConnection();
            nextAttempt = System.nanoTime() + TimeUnit.SECONDS.toNanos(retrySeconds);
            retrySeconds = Math.min(retrySeconds * 2, 60);
        }
    }

    private static void closeConnection() {
        if (discord != null) {
            try {
                discord.close();
            } catch (RuntimeException failure) {
                Veiled.LOGGER.debug("Could not close Discord presence connection", failure);
            }
            discord = null;
        }
        published = null;
    }

    public static void close() {
        stopping = true;
        if (executor == null) return;
        executor.execute(VeiledDiscordPresence::closeConnection);
        executor.shutdown();
    }
}
