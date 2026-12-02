package net.methanium.veiled.network;

import net.methanium.veiled.network.codec.cartography.*;
import net.methanium.veiled.network.codec.common.*;
import net.methanium.veiled.network.codec.gameplay.*;
import net.methanium.veiled.network.codec.reference.*;
import net.methanium.veiled.network.codec.setup.*;
import net.methanium.veiled.network.payload.gameplay.action.*;
import net.methanium.veiled.network.payload.gameplay.feedback.*;
import net.methanium.veiled.network.payload.gameplay.meeting.*;
import net.methanium.veiled.network.payload.gameplay.shop.*;
import net.methanium.veiled.network.payload.gameplay.spatial.*;
import net.methanium.veiled.network.payload.setup.map.*;
import net.methanium.veiled.network.payload.setup.room.*;
import net.methanium.veiled.network.payload.setup.roster.*;
import net.methanium.veiled.network.payload.setup.settings.*;
import net.methanium.veiled.network.payload.setup.snapshot.*;
import net.methanium.veiled.network.projection.gameplay.*;
import net.methanium.veiled.network.projection.reference.*;
import net.methanium.veiled.network.receiver.documents.*;
import net.methanium.veiled.network.receiver.gameplay.*;
import net.methanium.veiled.network.receiver.inventory.*;
import net.methanium.veiled.network.receiver.mapeditor.*;
import net.methanium.veiled.network.receiver.photography.*;
import net.methanium.veiled.network.receiver.setup.*;
import net.methanium.veiled.network.receiver.spatial.*;


import static org.junit.jupiter.api.Assertions.*;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.regex.Pattern;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

class DiagnosticTranslationsTest {
    @Test void errorAndValidationTranslationsExistInBothLanguages() throws Exception {
        var english = catalog("en_us");
        var german = catalog("de_de");
        var literalKey = Pattern.compile("\"((?:error|validation)\\.veiled\\.[a-z0-9_.]+)\"(?!\\s*\\+)");
        try (var paths = Files.walk(Path.of("src/java"))) {
            for (var path : paths.filter(value -> value.toString().endsWith(".java")).toList()) {
                var matches = literalKey.matcher(Files.readString(path));
                while (matches.find()) {
                    String key = matches.group(1);
                    if (key.endsWith(".")) continue;
                    assertTrue(english.has(key), path + ": " + key);
                    assertTrue(german.has(key), path + ": " + key);
                }
            }
        }
        for (var entry : english.entrySet()) {
            if (!entry.getKey().startsWith("error.veiled.") && !entry.getKey().startsWith("validation.veiled.")) continue;
            assertTrue(german.has(entry.getKey()), entry.getKey());
            assertEquals(placeholders(entry.getValue().getAsString()), placeholders(german.get(entry.getKey()).getAsString()), entry.getKey());
        }
    }

    @Test void compilerIssuesHaveTheExpectedArgumentCounts() throws Exception {
        var arguments = Map.ofEntries(
            Map.entry("acoustic.unresolved_entrance_axis", 3), Map.entry("acoustic.ambiguous_entrance_axis", 3),
            Map.entry("acoustic.malformed_door", 3),
            Map.entry("acoustic.door_outside_bounds", 3), Map.entry("acoustic.geometry_invalid", 0),
            Map.entry("acoustic.house_anchor_missing", 1), Map.entry("acoustic.house_room_invalid", 1),
            Map.entry("acoustic.shared_house_room", 2), Map.entry("acoustic.house_room_leak", 1),
            Map.entry("acoustic.ineffective_room_border", 0), Map.entry("acoustic.invalid_portal", 0),
            Map.entry("acoustic.orphan_portal", 0), Map.entry("acoustic.invalid_entrance_boundary", 0),
            Map.entry("acoustic.portal_geometry_missing", 0), Map.entry("navigation.destination_unreachable", 3),
            Map.entry("navigation.origin_invalid", 3), Map.entry("navigation.node_limit", 1), Map.entry("navigation.edge_limit", 1));
        for (String language : new String[]{"en_us", "de_de"}) {
            var text = catalog(language);
            for (var entry : arguments.entrySet()) {
                String key = "validation.veiled.map." + entry.getKey();
                assertTrue(text.has(key), key);
                assertEquals(entry.getValue().longValue(), placeholders(text.get(key).getAsString()), language + ": " + key);
            }
            assertFalse(text.has("setting.veiled.action_rejected_popup_ticks"));
        }
    }

    private static long placeholders(String text) { return Pattern.compile("%(?:[0-9]+\\$)?[sd]").matcher(text).results().count(); }

    private static JsonObject catalog(String language) throws Exception {
        try (var stream = DiagnosticTranslationsTest.class.getResourceAsStream("/assets/veiled/lang/" + language + ".json")) {
            assertNotNull(stream);
            return JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }
}
