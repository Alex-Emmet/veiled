package net.methanium.veiled.client.screen;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.methanium.veiled.client.screen.book.workspace.BookAndLetterClientGameTest;
import net.methanium.veiled.client.screen.setup.dashboard.SetupDashboardScreen;
import net.methanium.veiled.client.setup.ClientLobbySetupAccessState;
import net.methanium.veiled.client.setup.ClientRoomState;
import net.methanium.veiled.client.setup.ClientSetupSnapshotState;
import net.methanium.veiled.network.codec.setup.RoomProtocolLimits;
import net.methanium.veiled.server.ServerRuntime;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.network.chat.Component;

@SuppressWarnings("UnstableApiUsage")
public final class RoomRosterClientGameTest implements FabricClientGameTest {
    private static final String FIRST = "0Reserved00";
    private static final String SECOND = "0Reserved32";
    private record Reservation(UUID id, String name) {}

    @Override public void runTest(ClientGameTestContext context) {
        var operator = new net.methanium.veiled.fixtures.OperatorElevation();
        try (var world = context.worldBuilder().create()) {
            context.waitFor(client -> client.player != null && ClientRoomState.view() != null);
            int originalScale = context.computeOnClient(client -> client.options.guiScale().get());
            var reservations = java.util.stream.IntStream.rangeClosed(0, RoomProtocolLimits.ROSTER_PAGE_SIZE)
                .mapToObj(i -> new Reservation(UUID.randomUUID(), "0Reserved%02d".formatted(i))).toList();
            try {
                var written = world.getServer().computeOnServer(server -> {
                    operator.grant(server, server.getPlayerList().getPlayers().getFirst());
                    return updateReservations(reservations, ServerRuntime.get(server).connections()::explicitlyJoin);
                });
                awaitReservations(context, written);
                context.waitFor(client -> ClientLobbySetupAccessState.canOpen()
                    && ClientRoomState.view().roster().size() == RoomProtocolLimits.ROSTER_PAGE_SIZE + 2);
                context.runOnClient(client -> {
                    var room = ClientRoomState.view();
                    if (room.roster().own() == null || !room.roster().own().playerId().equals(client.player.getUUID())
                            || room.players().stream().anyMatch(row -> row.playerId().equals(client.player.getUUID()))) {
                        throw new AssertionError("Self row was not supplied independently of the first page");
                    }
                    client.gui.setScreen(new InventoryScreen(client.player));
                });
                context.waitFor(client -> client.gui.screen() instanceof SetupDashboardScreen && ClientSetupSnapshotState.available() != null);
                context.runOnClient(client -> {
                    client.options.guiScale().set(1);
                    client.resizeGui();
                    ((SetupDashboardScreen) client.gui.screen()).showParticipants();
                });
                context.waitFor(client -> hasPlayer(client.gui.screen(), FIRST));
                capture(context, 0);

                context.runOnClient(client -> click(client.gui.screen(), "gui.veiled.next"));
                context.waitFor(client -> hasPlayer(client.gui.screen(), SECOND) && !hasPlayer(client.gui.screen(), FIRST));
                capture(context, 12);
                context.runOnClient(client -> click(client.gui.screen(), "gui.veiled.previous"));
                context.waitFor(client -> hasPlayer(client.gui.screen(), FIRST) && !hasPlayer(client.gui.screen(), SECOND));
                capture(context, 24);
            } finally {
                try {
                    var reset = world.getServer().computeOnServer(server ->
                        updateReservations(reservations, ServerRuntime.get(server).connections()::resetJoinState));
                    awaitReservations(context, reset);
                } finally {
                    context.runOnClient(client -> {
                        client.options.guiScale().set(originalScale);
                        client.resizeGui();
                    });
                    world.getServer().runOnServer(operator::restore);
                }
            }
        }
    }

    private static CompletableFuture<Long> updateReservations(java.util.List<Reservation> reservations,
            java.util.function.BiFunction<UUID, String, CompletableFuture<Long>> update) {
        var completion = CompletableFuture.completedFuture(0L);
        for (var reservation : reservations) {
            completion = completion.thenCompose(ignored -> update.apply(reservation.id(), reservation.name()));
        }
        return completion;
    }

    private static void awaitReservations(ClientGameTestContext context, CompletableFuture<Long> completion) {
        for (int tick = 0; tick < 600 && !completion.isDone(); tick++) context.waitTick();
        if (!completion.isDone()) throw new AssertionError("Roster reservations did not settle");
        completion.join();
    }

    private static boolean hasPlayer(Screen screen, String name) {
        return screen != null && screen.children().stream().anyMatch(child ->
            child instanceof Button button && button.visible && button.getMessage().getString().startsWith(name));
    }

    private static void click(Screen screen, String key) {
        var button = MatchSetupClientGameTest.button(screen, Component.translatable(key).getString());
        var click = BookAndLetterClientGameTest.click(button.getX() + button.getWidth() / 2, button.getY() + button.getHeight() / 2);
        if (!button.active || !button.visible || !screen.mouseClicked(click, false)) {
            throw new AssertionError("Roster page control was unavailable");
        }
        screen.mouseReleased(click);
    }

    private static void capture(ClientGameTestContext context, int first) {
        if (!Boolean.getBoolean("veiled.captureRoomRoster")) return;
        for (int frame = first; frame < first + 12; frame++) {
            context.waitTick();
            context.takeScreenshot("room-roster-frame-%04d".formatted(frame));
        }
    }
}
