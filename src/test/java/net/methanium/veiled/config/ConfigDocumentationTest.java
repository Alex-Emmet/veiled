package net.methanium.veiled.config;

import net.methanium.veiled.config.model.GameConfigs;
import net.methanium.veiled.config.settings.ConfigDocumentation;
import net.methanium.veiled.config.settings.GameSettingCatalog;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

class ConfigDocumentationTest {
    @Test
    void documentedSettingsMatchDefaultsIdentifiersAndTranslations() throws Exception {
        assertEquals(ConfigDocumentation.markdown(), Files.readString(Path.of("docs/settings-reference.md")));
        var translations = com.google.gson.JsonParser.parseString(
            Files.readString(Path.of("src/resources/assets/veiled/lang/en_us.json"))).getAsJsonObject();
        var ids = new java.util.HashSet<String>();
        for (var setting : ConfigDocumentation.settings()) {
            assertTrue(ids.add(setting.settingId()), setting.settingId());
            assertTrue(translations.has(setting.translationKey()), setting.translationKey());
            var descriptor = GameSettingCatalog.require(setting.settingId());
            assertEquals(descriptor.configuredValue(GameConfigs.standard()), descriptor.parse(setting.defaultValue()), setting.settingId());
        }
    }
}
