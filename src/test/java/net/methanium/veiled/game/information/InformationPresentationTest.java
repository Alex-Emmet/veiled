package net.methanium.veiled.game.information;

import net.methanium.veiled.game.content.core.abilities.policy.*;

import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.content.*;

import net.methanium.veiled.game.content.ContentCatalog;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.mechanics.ability.definition.AbilityRegistry;
import net.methanium.veiled.game.knowledge.information.value.InformationPresentations;

class InformationPresentationTest {
    @Test
    void everyCoreKnowledgeProducerHasAPresentationWithMatchingDeliveryTiming() throws Exception {
        AbilityRegistry.initialize();
        var content = ContentCatalog.fromRegistries();
        Path core = Path.of("engine/src/main/java/net/methanium/veiled/game/content/core");
        String source = Files.readString(core.resolve("CoreInformationAbilities.java"))
            + Files.readString(core.resolve("abilities/information/JugglerInformation.java"))
            + Files.readString(core.resolve("CoreActionAbilities.java"))
            + Files.readString(core.resolve("CoreEventAbilities.java"));
        var registrations = Pattern.compile("(?:AbilityBuilders\\.\\w+|startingCandidateInformation)\\(\"([^\"]+)\"").matcher(source);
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
            if (!body.startsWith("startingCandidateInformation(")
                    && !Pattern.compile("\\bobserve(?:Fixed)?\\(|observeHistoricalRegistration\\(|effects\\.(?:observe|knowledge)\\(").matcher(body).find()) continue;
            String id = ids.get(index);
            var presentation = assertDoesNotThrow(() -> InformationPresentations.require(id), id);
            assertEquals(content.ability(id).deliveryTiming(), presentation.deliveryTiming(), id);
            assertNotNull(presentation.valueType(), id);
            assertNotNull(presentation.kind(), id);
            assertFalse(presentation.sentenceKey().isBlank(), id);
            producers++;
        }
        assertEquals(21, producers);
        assertThrows(IllegalArgumentException.class, () -> InformationPresentations.require("new_information_ability"));
    }
}
