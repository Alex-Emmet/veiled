package net.methanium.veiled.client.atmosphere;

import static net.methanium.veiled.client.atmosphere.RendererRuntimeSetting.BLOOM_THRESHOLD;
import static net.methanium.veiled.client.atmosphere.RendererRuntimeSetting.SHADOW_NORMAL_BIAS_TEXELS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.google.gson.JsonParser;
import java.util.Map;
import net.methanium.veiled.client.atmosphere.ClientRendererParameters.Snapshot;
import net.methanium.veiled.client.atmosphere.RendererPreferencesStore.Document;
import org.junit.jupiter.api.Test;

final class RendererPreferencesDocumentTest {
    @Test
    void parsesLegacyTexelsExactlyWithoutChangingPercentageSettings() {
        var supported = Map.of("0.0", 0, "0.25", 25, "0.5", 50, "0.75", 75, "1.0", 100);
        supported.forEach((text, value) -> assertEquals(value, Document.parseLegacy(SHADOW_NORMAL_BIAS_TEXELS, text)));
        assertThrows(IllegalArgumentException.class, () -> Document.parseLegacy(SHADOW_NORMAL_BIAS_TEXELS, "0.51"));
        assertThrows(ArithmeticException.class, () -> Document.parseLegacy(SHADOW_NORMAL_BIAS_TEXELS, "0.251"));
        assertEquals(72, Document.parseLegacy(BLOOM_THRESHOLD, "72"));
        assertThrows(IllegalArgumentException.class, () -> Document.parseLegacy(BLOOM_THRESHOLD, "0.72"));
    }

    @Test
    void upgradesAnExistingDocumentAndPreservesADefaultResetAcrossRestart() {
        var previous = read("""
            {"schemaVersion":1,"values":{"BLOOM_THRESHOLD":100}}
            """);
        var legacy = new Snapshot(Map.of(BLOOM_THRESHOLD, 32, SHADOW_NORMAL_BIAS_TEXELS, 75));
        var migrated = previous.migrate(legacy);
        assertEquals(100, migrated.snapshot().value(BLOOM_THRESHOLD));
        assertEquals(75, migrated.snapshot().value(SHADOW_NORMAL_BIAS_TEXELS));

        var reset = new Document(migrated.snapshot().with(SHADOW_NORMAL_BIAS_TEXELS, 50), migrated.schema());
        var restarted = read(reset.json().toString()).migrate(legacy);
        assertEquals(reset, restarted);
    }

    @Test
    void preservesAnExplicitValueInAnOlderDocument() {
        var previous = read("""
            {"schemaVersion":1,"values":{"SHADOW_NORMAL_BIAS_TEXELS":25}}
            """);
        var legacy = new Snapshot(Map.of(SHADOW_NORMAL_BIAS_TEXELS, 75));
        assertEquals(25, previous.migrate(legacy).snapshot().value(SHADOW_NORMAL_BIAS_TEXELS));
    }

    private static Document read(String text) {
        return Document.read(JsonParser.parseString(text).getAsJsonObject());
    }
}
