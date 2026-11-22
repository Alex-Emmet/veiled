package net.methanium.veiled.infrastructure.world.runtime;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.client.screen.book.workspace.BookAndLetterClientGameTest;
import net.methanium.veiled.client.screen.setup.room.LobbyReleaseBrowserScreen;
import net.methanium.veiled.client.screen.setup.room.LobbyStatusScreen;
import net.methanium.veiled.client.setup.ClientRoomState;
import net.methanium.veiled.network.view.setup.room.LobbyAdminView;
import net.methanium.veiled.network.view.setup.room.LobbyDiagnosticView;
import net.methanium.veiled.network.view.setup.room.LobbyStatusView;
import net.methanium.veiled.network.view.setup.room.RoomView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;

final class LobbyStatusClientChecks {
    private LobbyStatusClientChecks() {}

    static void longStatusAndRevokedBrowser(Minecraft client) {
        var room = ClientRoomState.view();
        var status = room.lobbyStatus().orElseThrow();
        var original = status.administration().orElseThrow();
        var restart = original.nextRestart();
        var longRestart = new LobbyAdminView.NextRestart(true, Optional.of("r".repeat(LobbyAdminView.MAX_RELEASE_ID)),
            restart.stabilityMillis(), restart.availability(), restart.unresolvedOperation(), restart.revision());
        var diagnostic = new LobbyDiagnosticView(LobbyDiagnosticView.Reason.ARTIFACT_VERIFICATION, Optional.of(UUID.randomUUID()));
        var detailed = new LobbyAdminView(longRestart, original.inventoryGeneration(), original.installedRelease(),
            original.readyRelease(), original.stableRelease(), original.stability(), original.cleanupPending(), original.preparationStep(),
            original.finalization(), Optional.of(diagnostic), original.finalizationFailure(), Optional.empty(), Set.of());
        withAdministration(room, status, Optional.of(detailed));

        var screen = new LobbyStatusScreen(client.gui.screen(), () -> {});
        client.gui.setScreen(screen);
        screen.resize(240, 170);
        var browserButton = browserButton(screen).orElseThrow();
        int initialY = browserButton.getY();
        int scrolls = 0;
        while (!browserButton.visible && screen.mouseScrolled(screen.width / 2.0, 30, 0, -1)) scrolls++;
        if (scrolls == 0 || !browserButton.visible || initialY == browserButton.getY()) {
            throw new AssertionError("The long diagnostic did not scroll to the release browser control");
        }

        screen.mouseClicked(BookAndLetterClientGameTest.click(browserButton.getX() + 2, browserButton.getY() + 2), false);
        if (!(client.gui.screen() instanceof LobbyReleaseBrowserScreen browser)) {
            throw new AssertionError("Scrolled lobby status could not open the release browser");
        }

        withAdministration(ClientRoomState.view(), status, Optional.empty());
        browser.refreshFromView();
        if (client.gui.screen() != screen || browserButton(screen).filter(button -> button.visible).isPresent()) {
            throw new AssertionError("Permission revocation left the release browser or its control available");
        }
        screen.onClose();
    }

    private static Optional<Button> browserButton(LobbyStatusScreen screen) {
        var title = Component.translatable("lobby.veiled.browser.title");
        return screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
            .filter(button -> button.getMessage().equals(title)).findFirst();
    }

    private static void withAdministration(RoomView room, LobbyStatusView status, Optional<LobbyAdminView> administration) {
        var projection = new LobbyStatusView(status.destination(), status.lifecycle(), status.preparationGeneration(),
            status.tutorialAdmission(), administration);
        ClientRoomState.update(new RoomView(room.roomEpoch(), room.roomRevision() + 1, room.mode(), room.stage(), room.surface(),
            room.capabilities(), room.configRevision(), room.editorContextRevision(), room.rosterRevision(), room.publicRulesRevision(),
            room.players(), room.startStatus(), room.matchId(), room.resultMatchId(), room.waitingCycle(), room.selectionRevision(),
            room.joinCode(), room.preferenceRevision(), Optional.of(projection)));
    }
}
