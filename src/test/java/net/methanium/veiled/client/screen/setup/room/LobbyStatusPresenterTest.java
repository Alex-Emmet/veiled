package net.methanium.veiled.client.screen.setup.room;

import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import net.methanium.veiled.network.payload.setup.room.LobbyActionResultPayload;
import net.methanium.veiled.network.view.setup.room.LobbyAdminAction;
import net.methanium.veiled.network.view.setup.room.LobbyAdminView;
import net.methanium.veiled.network.view.setup.room.LobbyDiagnosticView;
import net.methanium.veiled.network.view.setup.room.LobbyPresence;
import net.methanium.veiled.network.view.setup.room.LobbyStatusView;
import org.junit.jupiter.api.Test;

final class LobbyStatusPresenterTest {
    @Test void displayedStatesHaveEnglishAndGermanText() throws IOException {
        for (String locale : List.of("en_us", "de_de")) {
            try (var reader = Files.newBufferedReader(Path.of("src/resources/assets/veiled/lang/" + locale + ".json"))) {
                var strings = JsonParser.parseReader(reader).getAsJsonObject();
                var groups = List.of(
                    new Group("destination", LobbyStatusView.Destination.values()),
                    new Group("status", LobbyStatusView.Lifecycle.values()),
                    new Group("placement", LobbyPresence.values()),
                    new Group("tutorial", LobbyStatusView.TutorialAdmission.values(), "NOT_REQUIRED", "READY"),
                    new Group("preparation", LobbyAdminView.PreparationStep.values(), "NONE"),
                    new Group("stability", LobbyAdminView.Stability.values()),
                    new Group("finalization", LobbyAdminView.Finalization.values(), "NOT_REQUIRED"),
                    new Group("diagnostic", LobbyDiagnosticView.Reason.values()),
                    new Group("action", LobbyAdminAction.values()),
                    new Group("action", LobbyActionResultPayload.Status.values()),
                    new Group("browser.result", net.methanium.veiled.network.payload.setup.room.LobbyReleaseBrowserResult.Status.values()));
                for (var group : groups) {
                    for (var value : group.values()) {
                        if (group.hidden().contains(value.name())) continue;
                        var key = "lobby.veiled." + group.prefix() + "." + value.name().toLowerCase(Locale.ROOT);
                        assertTrue(strings.has(key) && !strings.get(key).getAsString().isBlank(), () -> locale + " " + key);
                    }
                }
            }
        }
    }

    private record Group(String prefix, Enum<?>[] values, List<String> hidden) {
        Group(String prefix, Enum<?>[] values, String... hidden) {
            this(prefix, values, List.of(hidden));
        }
    }
}
