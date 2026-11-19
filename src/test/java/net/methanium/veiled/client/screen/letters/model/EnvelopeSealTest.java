package net.methanium.veiled.client.screen.letters.model;

import static org.junit.jupiter.api.Assertions.*;
import java.util.Locale;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

class EnvelopeSealTest {
    @Test
    void allSealsExistAtExpectedResolution() throws Exception {
        for (var seal : EnvelopeSeal.values()) {
            String path = "assets/veiled/textures/gui/sprites/ui/seals/" + seal.name().toLowerCase(Locale.ROOT) + ".png";
            try (var stream = getClass().getClassLoader().getResourceAsStream(path)) {
                assertNotNull(stream, path);
                var image = ImageIO.read(stream);
                assertNotNull(image, path);
                assertEquals(32, image.getWidth(), path);
                assertEquals(32, image.getHeight(), path);
            }
        }
    }
}
