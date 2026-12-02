package net.methanium.veiled.server.presentation;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.Properties;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.network.atmosphere.ShaderAtmospherePayload;

final class ShaderAtmosphereConfig {
    private ShaderAtmosphereConfig() {}

    static ShaderAtmospherePayload read(Path path) {
        var properties = new Properties();

        try (var input = Files.newInputStream(path)) {
            properties.load(input);
        } catch (NoSuchFileException ignored) {
            return ShaderAtmospherePayload.DEFAULT;
        } catch (IOException | IllegalArgumentException exception) {
            Veiled.LOGGER.warn("Could not read shader atmosphere settings from {}", path, exception);
            return ShaderAtmospherePayload.DEFAULT;
        }

        return new ShaderAtmospherePayload(readSetting(properties, "fog-density", 0, 1),
            readSetting(properties, "cloud-density", 0, 1), readSetting(properties, "cloud-scale", 0.25f, 4));
    }

    private static float readSetting(Properties properties, String key, float min, float max) {
        String value = properties.getProperty(key, "").strip();
        if (value.isEmpty()) return -1;

        try {
            float setting = Float.parseFloat(value);
            if (setting >= min && setting <= max) return setting;
        } catch (NumberFormatException ignored) {
        }

        Veiled.LOGGER.warn("Ignoring invalid shader atmosphere setting {}. Expected a number from {} to {}.", key, min, max);
        return -1;
    }
}
