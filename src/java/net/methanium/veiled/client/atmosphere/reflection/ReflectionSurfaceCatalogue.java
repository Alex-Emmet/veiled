package net.methanium.veiled.client.atmosphere.reflection;

import com.google.gson.Gson;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.minecraft.resources.Identifier;

record ReflectionSurfaceCatalogue(List<Sprite> sprites, float[] stamp) {
    private record Material(Reflection reflection) {}
    private record Reflection(String mode, List<SpriteEntry> sprites) {}
    private record Source(String schema, List<Material> materials) {}
    private record SpriteEntry(String base, String control, int width, int height, String baseSha256) {}
    record Sprite(Identifier base, Identifier control, int width, int height, String baseSha256) {}

    static ReflectionSurfaceCatalogue load() throws IOException {
        try (var stream = ReflectionSurfaceCatalogue.class.getResourceAsStream("/assets/veiled/surface_materials/catalogue.json")) {
            if (stream == null) throw new IOException("Missing Veiled reflection surface catalogue");
            byte[] bytes = stream.readAllBytes();
            var catalogue = new Gson().fromJson(new String(bytes, StandardCharsets.UTF_8), Source.class);
            if (!"veiled:surface-materials/v1".equals(catalogue.schema())) {
                throw new IOException("Unsupported Veiled reflection surface catalogue");
            }

            var sprites = new ArrayList<Sprite>();
            for (var material : catalogue.materials()) {
                if (!"control_sprite".equals(material.reflection().mode())) continue;

                for (var sprite : material.reflection().sprites()) {
                    Identifier id = Identifier.parse(sprite.control());
                    Identifier pixels = Identifier.fromNamespaceAndPath(id.getNamespace(), "textures/" + id.getPath() + ".png");
                    sprites.add(new Sprite(Identifier.parse(sprite.base()), pixels, sprite.width(), sprite.height(), sprite.baseSha256()));
                }
            }
            byte[] digest = PackageHashes.sha256Digest().digest(bytes);
            float[] stamp = new float[4];
            for (int i = 0; i < stamp.length; i++) {
                stamp[i] = (Byte.toUnsignedInt(digest[2 * i]) << 8) | Byte.toUnsignedInt(digest[2 * i + 1]);
            }
            return new ReflectionSurfaceCatalogue(List.copyOf(sprites), stamp);
        }
    }
}
