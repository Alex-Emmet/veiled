package net.methanium.veiled.client.screen;

import static net.methanium.veiled.client.screen.MatchSetupClientGameTest.button;
import static net.methanium.veiled.client.screen.MatchSetupClientGameTest.escape;
import com.mojang.blaze3d.platform.InputConstants;
import net.methanium.veiled.client.setup.ClientSetupRecovery;
import net.methanium.veiled.client.setup.ClientSetupDelivery;
import net.methanium.veiled.network.payload.setup.snapshot.SetupSnapshotPayload;
import net.methanium.veiled.client.setup.ClientSetupSnapshotState;
import net.methanium.veiled.client.screen.setup.dashboard.SetupDashboardScreen;
import net.methanium.veiled.server.SetupApplicationGameTests.ClientFixture;
import net.methanium.veiled.network.payload.setup.snapshot.SetupPatch;
import net.methanium.veiled.network.payload.setup.settings.ApplyGameSettingOverridesPayload;
import net.methanium.veiled.network.payload.setup.snapshot.SetupApplyResultPayload;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.methanium.veiled.client.screen.setup.dashboard.SetupDashboardModel;
import net.methanium.veiled.client.screen.setup.roster.RosterSetupScreen;
import net.methanium.veiled.client.screen.setup.settings.SetupGameSettingsScreen;
import net.methanium.veiled.client.setup.ClientSetupOperations;
import net.methanium.veiled.network.payload.setup.snapshot.SetupPreviewProtocol;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

final class SetupRecoveryClientScenario {
    static void commandsAndMutation(ClientGameTestContext context, TestServerContext serverContext) {
        publicationAvailability(context, serverContext);
        context.runOnClient(client -> ClientSetupSnapshotState.clear());
        serverContext.runOnServer(server -> server.getCommands().performPrefixedCommand(
            server.getPlayerList().getPlayers().getFirst().createCommandSourceStack(), "veiled match setup"));
        context.waitFor(client -> client.gui.screen() instanceof SetupDashboardScreen && ClientSetupSnapshotState.match() != null);
        serverContext.runOnServer(server -> server.getCommands().performPrefixedCommand(
            server.getPlayerList().getPlayers().getFirst().createCommandSourceStack(), "veiled roster edit"));
        context.waitFor(client -> client.gui.screen() instanceof RosterSetupScreen && ClientSetupSnapshotState.roster() != null);
        var fixture = new AtomicReference<ClientFixture>();
        try {
            serverContext.runOnServer(server -> {
                fixture.set(new ClientFixture(server));
                server.getCommands().performPrefixedCommand(
                    server.getPlayerList().getPlayers().getFirst().createCommandSourceStack(), "veiled settings edit");
            });
            context.waitFor(client -> client.gui.screen() instanceof SetupGameSettingsScreen && ClientSetupSnapshotState.settings() != null);
            var opened = new AtomicReference<Screen>();
            serverContext.runOnServer(server -> fixture.get().holdMutationSnapshots());
            context.runOnClient(client -> {
                opened.set(client.gui.screen());
                if (!ClientSetupOperations.apply(SetupPatch.settings(List.of(
                        new ApplyGameSettingOverridesPayload.Change("freeDayTicks", false, "8m"))), null))
                    throw new AssertionError("Setup mutation could not start");
            });
            context.waitFor(client -> fixture.get().first() != null);
            context.runOnClient(client -> {
                if (!ClientSetupOperations.awaitingAcknowledgment()) throw new AssertionError("Lost reply completed a mutation");
                ClientSetupOperations.retry();
            });
            context.waitFor(client -> ClientSetupOperations.phase() == ClientSetupOperations.Phase.WAITING_FOR_SNAPSHOT);
            var replay = fixture.get().replay();
            if (replay == null || replay.status() != SetupApplyResultPayload.Status.APPLIED || !replay.equals(fixture.get().first()))
                throw new AssertionError("Retry did not deliver the original committed acknowledgment");
            serverContext.runOnServer(fixture.get()::releaseSnapshot);
            context.waitFor(client -> !ClientSetupOperations.pending()
                && ClientSetupSnapshotState.current().configRevision() == replay.configRevision());
            context.runOnClient(client -> {
                if (client.gui.screen() != opened.get()) throw new AssertionError("Snapshot changed settings navigation");
                if (ClientSetupSnapshotState.settings().settings().stream().noneMatch(entry ->
                        entry.id().equals("freeDayTicks") && "8m".equals(entry.inputValue())))
                    throw new AssertionError("The settings view did not update after installing the committed snapshot");
            });
        } finally {
            serverContext.runOnServer(server -> {
                if (fixture.get() != null) fixture.get().restore();
            });
        }
    }

    private static void publicationAvailability(ClientGameTestContext context, TestServerContext server) {
        var fixture = server.computeOnServer(instance -> new ClientFixture(instance, List.of("harbor", "orchard")));
        int scale = context.computeOnClient(client -> client.options.guiScale().get());
        try {
            server.runOnServer(instance -> fixture.persistSelection());
            context.runOnClient(client -> {
                MatchSetupClientGameTest.setGuiScale(client, 1);
                client.gui.setScreen(new SetupDashboardScreen());
            });
            context.waitFor(client -> ClientSetupSnapshotState.available() != null
                && "harbor".equals(ClientSetupSnapshotState.match().selectedMapId())
                && ClientSetupSnapshotState.match().selectedMap() != null
                && ClientSetupSnapshotState.match().selectedMap().publicationIssue().isEmpty()
                && ClientSetupSnapshotState.revisionsCurrent());
            capturePublication(context, "setup-saved-selection", 0);

            server.runOnServer(instance -> fixture.removeSelectedPublicationDefinition());
            context.waitFor(client -> ClientSetupSnapshotState.available() != null
                && ClientSetupSnapshotState.match().issues().stream().anyMatch(issue -> issue.code().equals("map.publication.unavailable")));
            context.runOnClient(client -> {
                var match = ClientSetupSnapshotState.match();
                if (!"harbor".equals(match.selectedMapId()) || match.selectedMap() == null
                        || match.selectedMap().publicationIssue().isEmpty()
                        || button(client.gui.screen(), Component.translatable("screen.veiled.match_setup.start").getString()).active) {
                    throw new AssertionError("Unavailable native publication lost its saved selection or failed to block Start");
                }
            });
            server.runOnServer(instance -> fixture.requirePersistedMap("harbor"));
            capturePublication(context, "setup-unavailable-selection", 8);

            context.clickScreenButton("screen.veiled.dashboard.map");
            context.runOnClient(client -> {
                var unavailable = button(client.gui.screen(), "harbor ✓");
                var alternative = button(client.gui.screen(), "orchard");
                if (!unavailable.visible || unavailable.active || !alternative.visible || !alternative.active) {
                    throw new AssertionError("The map page did not keep the unavailable selection visible and offer the alternative");
                }
            });
            var cursor = context.computeOnClient(client -> {
                var screen = client.gui.screen();
                var alternative = button(screen, "orchard");
                return new double[] {
                    (alternative.getX() + alternative.getWidth() / 2.0) * client.getWindow().getScreenWidth() / screen.width,
                    (alternative.getY() + alternative.getHeight() / 2.0) * client.getWindow().getScreenHeight() / screen.height
                };
            });
            context.getInput().setCursorPos(cursor[0], cursor[1]);
            capturePublication(context, "setup-map-choices", 16);
            context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
            context.waitFor(client -> SetupDashboardModel.get().preview() != null);
            context.runOnClient(client -> {
                var model = SetupDashboardModel.get();
                if (!model.canApply()) throw new AssertionError("Replacement map preview blocked Apply: " + model.preview().errorKey());
            });
            capturePublication(context, "setup-previewed-selection", 24);
            context.clickScreenButton("screen.veiled.game_settings.apply");
            context.waitFor(client -> ClientSetupSnapshotState.available() != null
                && "orchard".equals(ClientSetupSnapshotState.match().selectedMapId()) && !ClientSetupOperations.pending());
            server.runOnServer(instance -> fixture.requirePersistedMap("orchard"));
            capturePublication(context, "setup-recovered-selection", 32);
        } finally {
            context.runOnClient(client -> {
                client.gui.setScreen(null);
                MatchSetupClientGameTest.setGuiScale(client, scale);
            });
            server.runOnServer(instance -> fixture.restore());
        }
    }

    private static void capturePublication(ClientGameTestContext context, String name, int firstFrame) {
        if (!Boolean.getBoolean("veiled.captureSetupPublication")) return;
        context.waitTick();
        context.takeScreenshot(name);
        for (int frame = firstFrame; frame < firstFrame + 8; frame++) {
            context.waitTick();
            context.takeScreenshot("setup-publication-frame-%04d".formatted(frame));
        }
    }

    private static java.util.UUID pendingRequest() {
        try {
            var field = ClientSetupRecovery.class.getDeclaredField("pending");
            field.setAccessible(true);
            return (java.util.UUID) field.get(null);
        } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
    }

    static void run(Minecraft client) {
        var cached = ClientSetupSnapshotState.available();
        ClientSetupSnapshotState.clear();
        ClientSetupRecovery.clear();
        var screen = new SetupDashboardScreen();
        client.gui.setScreen(screen);
        ClientSetupRecovery.tick(client); screen.tick();
        var first = pendingRequest();
        advanceDeadline("expires");
        ClientSetupRecovery.tick(client); screen.tick();
        if (button(screen, Component.translatable("screen.veiled.match_setup.start").getString()).active)
            throw new AssertionError("Timed out screen enabled Start from cached data");
        button(screen, Component.translatable("gui.veiled.back").getString());
        advanceDeadline("next");
        ClientSetupRecovery.tick(client); screen.tick();
        var current = pendingRequest();
        if (first.equals(current)) throw new AssertionError("Retry reused an old request ID");
        ClientSetupRecovery.failed(new net.methanium.veiled.network.payload.setup.snapshot.SetupSnapshotFailurePayload(first, "error.veiled.setup.unavailable"));
        if (!current.equals(pendingRequest())) throw new AssertionError("Stale failure cancelled the current request");
        ClientSetupSnapshotState.accept(cached);
        ClientSetupDelivery.snapshot(client, responseFor(cached, current));
        if (pendingRequest() != null || ClientSetupSnapshotState.current() != cached)
            throw new AssertionError("Equal-revision reply did not complete the request without reinstalling content");
        screen.tick();
        if (!button(screen, Component.translatable("screen.veiled.match_setup.start").getString()).active)
            throw new AssertionError("Equal-revision response did not release loading");
        ClientSetupRecovery.failed(new net.methanium.veiled.network.payload.setup.snapshot.SetupSnapshotFailurePayload(current, "error.veiled.setup.unavailable"));
        if (!button(screen, Component.translatable("screen.veiled.match_setup.start").getString()).active)
            throw new AssertionError("Late failure replaced a successful snapshot");
        var rejected = new SetupDashboardScreen();
        ClientSetupSnapshotState.clear(); ClientSetupRecovery.clear();
        client.gui.setScreen(rejected);
        ClientSetupRecovery.tick(client); rejected.tick();
        ClientSetupRecovery.failed(new net.methanium.veiled.network.payload.setup.snapshot.SetupSnapshotFailurePayload(pendingRequest(), "error.veiled.setup.unavailable"));
        rejected.tick();
        if (ClientSetupRecovery.error() == null) throw new AssertionError("Recovery hid its transient failure");
        rejected.keyPressed(escape());
        if (client.gui.screen() != null) throw new AssertionError("Error screen could not close");
        ClientSetupRecovery.clear();
        ClientSetupDelivery.open(client, ClientSetupDelivery.Destination.ROSTER, cached.rosterSetup().revision());
        if (client.gui.screen() != null) throw new AssertionError("Legacy open packet did not wait for a complete snapshot");
        ClientSetupRecovery.tick(client);
        var openRequest = pendingRequest();
        if (openRequest == null) throw new AssertionError("Pending navigation did not request a setup snapshot");
        ClientSetupDelivery.snapshot(client, responseFor(cached, openRequest));
        if (!(client.gui.screen() instanceof RosterSetupScreen))
            throw new AssertionError("Accepted setup snapshot did not finish pending roster navigation");
        rejectSupersededPreview(cached);
        client.gui.setScreen(null);
    }

    private static SetupSnapshotPayload responseFor(SetupSnapshotPayload cached, UUID request) {
        return new SetupSnapshotPayload(cached.roomEpoch(), cached.configRevision(), cached.editorContextRevision(),
            cached.rosterRevision(), request, cached.revision(), cached.matchSetup(), cached.rosterSetup(),
            cached.gameSettings(), cached.matchPresets(), cached.matchPresetLoadFailed());
    }

    private static void rejectSupersededPreview(SetupSnapshotPayload snapshot) {
        var model = SetupDashboardModel.get();
        model.stage(SetupPatch.settings(List.of(new ApplyGameSettingOverridesPayload.Change("freeDayTicks", false, "7m"))));
        try {
            var deadline = SetupDashboardModel.class.getDeclaredField("previewAt");
            var request = SetupDashboardModel.class.getDeclaredField("previewRequest");
            var generation = SetupDashboardModel.class.getDeclaredField("generation");
            deadline.setAccessible(true);
            request.setAccessible(true);
            generation.setAccessible(true);
            deadline.setLong(model, System.nanoTime() - 1);
            SetupDashboardModel.tick();
            var operation = (UUID) request.get(model);
            if (operation == null) throw new AssertionError("The draft did not send a preview request");
            long sent = generation.getLong(model);
            model.stage(SetupPatch.settings(List.of(new ApplyGameSettingOverridesPayload.Change("freeDayTicks", false, "9m"))));
            SetupDashboardModel.receive(new SetupPreviewProtocol.Result(snapshot.roomEpoch(), operation, sent,
                snapshot.rosterRevision(), snapshot.gameSettings(), snapshot.rosterSetup(), null, null, List.of(), ""));
            if (!operation.equals(request.get(model)) || model.preview() != null)
                throw new AssertionError("Superseded result completed the newer draft's preview");
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        } finally {
            model.discard();
        }
    }

    private static void advanceDeadline(String name) {
        try {
            var owner = ClientSetupRecovery.class.getDeclaredField("gate");
            owner.setAccessible(true);
            var gate = owner.get(null);
            var field = gate.getClass().getDeclaredField(name);
            field.setAccessible(true);
            field.setLong(gate, System.nanoTime() - 1);
        } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
    }
}
