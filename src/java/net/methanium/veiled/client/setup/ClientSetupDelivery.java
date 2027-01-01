package net.methanium.veiled.client.setup;

import java.util.Set;
import net.methanium.veiled.client.screen.LiveVeiledScreen;
import net.methanium.veiled.client.screen.setup.dashboard.MatchSetupViewConsumer;
import net.methanium.veiled.client.screen.setup.dashboard.SetupDashboardModel;
import net.methanium.veiled.client.screen.setup.dashboard.SetupDashboardScreen;
import net.methanium.veiled.client.screen.setup.room.RoomNavigation;
import net.methanium.veiled.client.screen.setup.roster.RosterSetupScreen;
import net.methanium.veiled.client.screen.setup.settings.GameSettingsViewConsumer;
import net.methanium.veiled.client.screen.setup.settings.SetupGameSettingsScreen;
import net.methanium.veiled.client.session.ClientUiRefresh;
import net.methanium.veiled.client.session.UiDomain;
import net.methanium.veiled.network.payload.setup.snapshot.SetupSnapshotPayload;
import net.minecraft.client.Minecraft;

public final class ClientSetupDelivery {
    public enum Destination { DASHBOARD, ROSTER, SETTINGS }

    private record Open(Destination destination, long revision) {}
    private static Open pending;

    private ClientSetupDelivery() {}

    public static void snapshot(Minecraft client, SetupSnapshotPayload payload) {
        var acceptance = ClientSetupSnapshotState.accept(payload);
        if (acceptance == ClientSetupSnapshotState.Acceptance.REJECTED) return;
        boolean changed = acceptance == ClientSetupSnapshotState.Acceptance.INSTALLED;
        if (changed) SetupDashboardModel.observe(payload);
        boolean opened = openReady(client);
        ClientSetupRecovery.accepted(payload);
        if (opened || !changed) return;
        var screen = client.gui.screen();
        if (screen instanceof LiveVeiledScreen) {
            ClientUiRefresh.request(client, Set.of(UiDomain.SETUP));
        } else if (screen instanceof MatchSetupViewConsumer consumer) {
            consumer.refreshFromMatchSetup();
        } else if (screen instanceof GameSettingsViewConsumer consumer) {
            consumer.refreshFromGameSettings();
        }
    }

    public static void open(Minecraft client, Destination destination, long revision) {
        var room = ClientRoomState.view();
        if (room != null && !room.capabilities().editSetup()) return;
        pending = new Open(destination, revision);
        if (!openReady(client)) ClientSetupRecovery.retry();
    }

    static boolean awaitingContent() { return pending != null; }

    private static boolean openReady(Minecraft client) {
        if (pending == null) return false;
        var snapshot = ClientSetupSnapshotState.available();
        if (snapshot == null) return false;
        var destination = pending.destination();
        long revision = switch (destination) {
            case DASHBOARD -> snapshot.matchSetup().revision();
            case ROSTER -> snapshot.rosterSetup().revision();
            case SETTINGS -> snapshot.gameSettings() == null ? -1 : snapshot.gameSettings().revision();
        };
        if (revision < pending.revision()) return false;
        pending = null;
        if (RoomNavigation.required()) {
            var lobby = RoomNavigation.root();
            client.gui.setScreen(lobby);
            switch (destination) {
                case DASHBOARD -> lobby.showStart();
                case ROSTER -> lobby.showRoles();
                case SETTINGS -> lobby.showRules();
            }
            return true;
        }
        client.gui.setScreen(switch (destination) {
            case DASHBOARD -> new SetupDashboardScreen();
            case ROSTER -> new RosterSetupScreen();
            case SETTINGS -> new SetupGameSettingsScreen(null);
        });
        return true;
    }

    public static void clear() { pending = null; }
}
