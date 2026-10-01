package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.ability.AbilityRegistry;
import net.methanium.veiled.game.information.InformationPresentations;

class InformationPresentationTest {
    @Test
    void everyCoreKnowledgeProducerHasAPresentationWithMatchingDeliveryTiming() throws Exception {
        AbilityRegistry.initialize();
        var content = ContentCatalog.fromRegistries();
        Path core = Path.of("src/java/net/methanium/veiled/game/core");
        String source = Files.readString(core.resolve("CoreInformationAbilities.java"))
            + Files.readString(core.resolve("CoreActionAbilities.java"))
            + Files.readString(core.resolve("CoreEventAbilities.java"));
        var registrations = Pattern.compile("AbilityBuilders\\.\\w+\\(\"([^\"]+)\"").matcher(source);
        var starts = new java.util.ArrayList<Integer>();
        var ids = new java.util.ArrayList<String>();
        while (registrations.find()) {
            starts.add(registrations.start());
            ids.add(registrations.group(1));
        }
        int producers = 0;
        for (int index = 0; index < ids.size(); index++) {
            int end = source.indexOf('(', starts.get(index));
            int depth = 0;
            boolean quoted = false;
            do {
                char next = source.charAt(end++);
                if (next == '\\' && quoted) end++;
                else if (next == '"') quoted = !quoted;
                else if (!quoted && next == '(') depth++;
                else if (!quoted && next == ')') depth--;
            } while (depth > 0);
            String body = source.substring(starts.get(index), end);
            if (!Pattern.compile("\\bobserve(?:Fixed)?\\(|effects\\.(?:observe|knowledge)\\(|InformationSafety\\.observeIfAmbiguous\\(").matcher(body).find()) continue;
            String id = ids.get(index);
            var presentation = assertDoesNotThrow(() -> InformationPresentations.require(id), id);
            assertEquals(content.ability(id).deliveryTiming(), presentation.deliveryTiming(), id);
            assertNotNull(presentation.valueType(), id);
            assertNotNull(presentation.kind(), id);
            assertFalse(presentation.sentenceKey().isBlank(), id);
            producers++;
        }
        assertEquals(20, producers);
        assertThrows(IllegalArgumentException.class, () -> InformationPresentations.require("new_information_ability"));
    }
}
