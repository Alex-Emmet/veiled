package net.methanium.veiled.server.presentation;

import java.nio.file.Files;
import java.nio.file.Path;
import net.methanium.veiled.network.atmosphere.ShaderAtmospherePayload;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.assertEquals;

class ShaderAtmosphereConfigTest {
    @TempDir Path directory;

    @Test
    void absentAndMalformedFilesUseTheDefaultSnapshot() throws Exception {
        var path = directory.resolve("shader-atmosphere.properties");
        assertEquals(ShaderAtmospherePayload.DEFAULT, ShaderAtmosphereConfig.read(path));

        Files.writeString(path, "fog-density=\\u0X00");
        assertEquals(ShaderAtmospherePayload.DEFAULT, ShaderAtmosphereConfig.read(path));
    }

    @Test
    void invalidValuesUseSentinelsIndependently() throws Exception {
        var path = Files.writeString(directory.resolve("shader-atmosphere.properties"), """
            fog-density = 1
            cloud-density = NaN
            cloud-scale = 0.25
            """);
        assertEquals(new ShaderAtmospherePayload(1, -1, 0.25f), ShaderAtmosphereConfig.read(path));

        Files.writeString(path, "cloud-scale=0.249");
        assertEquals(ShaderAtmospherePayload.DEFAULT, ShaderAtmosphereConfig.read(path));
    }
}
