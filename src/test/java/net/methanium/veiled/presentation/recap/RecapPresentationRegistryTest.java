package net.methanium.veiled.presentation.recap;

import net.methanium.veiled.game.mechanics.win.model.*;

import net.methanium.veiled.game.session.state.*;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonParser;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import net.methanium.veiled.game.session.state.GameOutcome;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.mechanics.win.model.WinClaim;
import net.methanium.veiled.game.mechanics.win.model.WinDecision;
import net.methanium.veiled.game.mechanics.win.model.WinPriority;
import net.methanium.veiled.network.recap.RecapProtocol;
import net.methanium.veiled.presentation.recap.model.RecapMessage;
import org.junit.jupiter.api.Test;

class RecapPresentationRegistryTest {
    private final RecapMessage.Player player = new RecapMessage.Player(UUID.randomUUID());

    @Test void validatesProjectorMessagesAndRejectsUntrustedKeysAndTypes() {
        var ability = RecapMessage.of("ability.veiled.hydra_consensus.name");
        var choice = RecapMessage.of("result.veiled.history.choice", player,
            new RecapMessage.Sequence(List.of(RecapMessage.of("result.veiled.value.player", player))),
            new RecapMessage.Nested(ability));
        assertDoesNotThrow(() -> RecapPresentationRegistry.validate(choice));
        assertDoesNotThrow(() -> RecapPresentationRegistry.validate(new VictoryStoryProjector().project(null, 0).title()));
        assertThrows(IllegalArgumentException.class, () -> RecapPresentationRegistry.validate(RecapMessage.of("result.veiled.anything")));
        assertThrows(IllegalArgumentException.class, () -> RecapPresentationRegistry.validate(RecapMessage.of("ability.veiled.../secret.name")));
        assertThrows(IllegalArgumentException.class, () -> RecapPresentationRegistry.validate(RecapMessage.of("result.veiled.value.role", new RecapMessage.Role("../saint"))));
        assertThrows(IllegalArgumentException.class, () -> RecapPresentationRegistry.validate(RecapMessage.of("result.veiled.value.role", player)));
        assertThrows(IllegalArgumentException.class, () -> RecapPresentationRegistry.validate(RecapMessage.of("result.veiled.history.choice", player)));
    }

    @Test void boundsNestedMessagesAndSequences() {
        RecapMessage value = RecapMessage.of("result.veiled.value.player", player);
        for (int i = 0; i < RecapProtocol.LIMITS.maxTextDepth(); i++)
            value = RecapMessage.of("result.veiled.value.list", new RecapMessage.Sequence(List.of(value)));
        RecapPresentationRegistry.validate(value);
        var tooDeep = RecapMessage.of("result.veiled.value.list", new RecapMessage.Sequence(List.of(value)));
        assertThrows(IllegalArgumentException.class, () -> RecapPresentationRegistry.validate(tooDeep));
        var tooMany = RecapMessage.of("result.veiled.value.list", new RecapMessage.Sequence(
            java.util.Collections.nCopies(RecapProtocol.LIMITS.maxListEntries() + 1, value)));
        assertThrows(IllegalArgumentException.class, () -> RecapPresentationRegistry.validate(tooMany));
    }

    @Test void validatesProjectedJointVictory() {
        var saint = new WinClaim(Team.BAD, WinPriority.ROLE_OVERRIDE, "saint_executed", "win.veiled.saint.executed", player.id(), "saint");
        var mayor = new WinClaim(Team.BAD, WinPriority.ROLE_OVERRIDE, "mayor_no_execution", "win.veiled.mayor", player.id(), "mayor");
        var outcome = new GameOutcome(Team.BAD, saint.ruleId(), saint.descriptionTranslationKey());
        var story = new VictoryStoryProjector().project(new WinDecision(outcome, saint, List.of(saint, mayor), List.of(), List.of()), 1);
        RecapPresentationRegistry.validate(story.title());
        story.subtitles().forEach(subtitle -> RecapPresentationRegistry.validate(subtitle.message()));
    }

    @Test void everyContractMatchesBothLocalePlaceholders() throws Exception {
        var field = RecapPresentationRegistry.class.getDeclaredField("CONTRACTS");
        field.setAccessible(true);
        @SuppressWarnings("unchecked") var contracts = (Map<String, List<?>>) field.get(null);
        var placeholder = Pattern.compile("%(?:(\\d+)\\$)?s");
        for (String locale : List.of("en_us", "de_de")) {
            try (var input = getClass().getResourceAsStream("/assets/veiled/lang/" + locale + ".json")) {
                assertNotNull(input);
                var translations = JsonParser.parseReader(new InputStreamReader(input, StandardCharsets.UTF_8)).getAsJsonObject();
                RecapPresentationRegistry.validateTemplates(translations.entrySet().stream().collect(java.util.stream.Collectors.toMap(
                    Map.Entry::getKey, entry -> entry.getValue().getAsString())));
                for (var entry : contracts.entrySet()) {
                    assertTrue(translations.has(entry.getKey()), locale + ": " + entry.getKey());
                    var matcher = placeholder.matcher(translations.get(entry.getKey()).getAsString());
                    var indices = new java.util.HashSet<Integer>();
                    int implicit = 0;
                    while (matcher.find()) indices.add(matcher.group(1) == null ? ++implicit : Integer.parseInt(matcher.group(1)));
                    var expected = new java.util.HashSet<Integer>();
                    for (int i = 1; i <= entry.getValue().size(); i++) expected.add(i);
                    assertEquals(expected, indices, locale + ": " + entry.getKey());
                }
            }
        }
    }
}
