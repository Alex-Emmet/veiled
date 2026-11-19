package net.methanium.veiled.client.screen;

import static net.methanium.veiled.client.screen.MatchSetupClientGameTest.button;
import static net.methanium.veiled.client.screen.MatchSetupClientGameTest.escape;
import net.methanium.veiled.client.setup.ClientSetupRecovery;
import net.methanium.veiled.client.setup.ClientSetupSnapshotState;
import net.methanium.veiled.client.screen.setup.dashboard.SetupDashboardScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

final class SetupRecoveryClientScenario {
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
        ClientSetupSnapshotState.update(cached);
        ClientSetupRecovery.accepted(cached); screen.tick();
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
        ClientSetupSnapshotState.update(cached); ClientSetupRecovery.accepted(cached);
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
