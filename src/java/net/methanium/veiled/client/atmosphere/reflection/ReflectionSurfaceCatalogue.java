package net.methanium.veiled.client.atmosphere.reflection;

import com.google.gson.Gson;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.minecraft.resources.Identifier;

record ReflectionSurfaceCatalogue(List<Sprite> sprites, float[] stamp, Basis basis) {
    private record Material(Reflection reflection) {}
    private record Reflection(String mode, String format, List<SpriteEntry> sprites) {}
    private record Source(String schema, List<Material> materials) {}
    private record SpriteEntry(String base, String control, int width, int height, String baseSha256) {}
    record Sprite(Identifier base, Identifier control, int width, int height, String baseSha256, boolean materialMap) {}
    record Basis(int width, int height, float[] values) {}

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
                var reflection = material.reflection();
                boolean materialMap = "material_map".equals(reflection.mode());
                if (!materialMap && !"control_sprite".equals(reflection.mode())) continue;
                String format = materialMap ? "veiled:roughness-normal-coverage/v1" : "veiled:reflection-strength-blur/v1";
                if (!format.equals(reflection.format())) throw new IOException("Unsupported Veiled reflection sprite format");

                for (var sprite : reflection.sprites()) {
                    Identifier id = Identifier.parse(sprite.control());
                    Identifier pixels = Identifier.fromNamespaceAndPath(id.getNamespace(), "textures/" + id.getPath() + ".png");
                    sprites.add(new Sprite(Identifier.parse(sprite.base()), pixels, sprite.width(), sprite.height(),
                        sprite.baseSha256(), materialMap));
                }
            }
            byte[] digest = PackageHashes.sha256Digest().digest(bytes);
            float[] stamp = new float[4];
            for (int i = 0; i < stamp.length; i++) {
                stamp[i] = (Byte.toUnsignedInt(digest[2 * i]) << 8) | Byte.toUnsignedInt(digest[2 * i + 1]);
            }
            Basis basis = sprites.stream().anyMatch(Sprite::materialMap) ? loadBasis() : null;
            return new ReflectionSurfaceCatalogue(List.copyOf(sprites), stamp, basis);
        }
    }

    private static Basis loadBasis() throws IOException {
        try (var stream = ReflectionSurfaceCatalogue.class.getResourceAsStream("/assets/veiled/surface_materials/roughness-basis.bin")) {
            if (stream == null) throw new IOException("Missing Veiled roughness basis");
            var input = new DataInputStream(stream);
            int width = input.readInt();
            int height = input.readInt();
            if (width < 2 || width > 129 || height < 2 || height > 65) throw new IOException("Invalid roughness basis dimensions");
            float[] values = new float[width * height * 2];
            for (int i = 0; i < values.length; i++) {
                float value = input.readFloat();
                if (!(value >= 0.0f && value <= 1.0f)) throw new IOException("Invalid roughness basis sample");
                values[i] = value;
            }
            if (input.read() != -1) throw new IOException("Unexpected roughness basis data");
            return new Basis(width, height, values);
        }
    }
}
