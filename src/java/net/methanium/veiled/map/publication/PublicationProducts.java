package net.methanium.veiled.map.publication;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Map;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.publication.PublicationRepository.ArtifactKind;
import net.methanium.veiled.map.publication.PublicationRepository.Manifest;
import net.methanium.veiled.map.publication.PublicationRepository.Receipt;

public final class PublicationProducts {
    public record ProductRef(ArtifactKind kind, Receipt receipt, String encodedTemplateId, long encodedRevision) {}

    private final Map<ArtifactKind, ProductRef> products;

    private PublicationProducts(Map<ArtifactKind, ProductRef> products) {
        this.products = Map.copyOf(products);
    }

    public ProductRef find(ArtifactKind kind) { return products.get(kind); }

    public ProductRef require(ArtifactKind kind) throws IOException {
        var product = find(kind);
        if (product == null) throw new IOException("Publication is missing " + kind);
        return product;
    }

    public void requireSharedRevision(MapDefinition definition) throws IOException {
        if (!hasSharedRevision(definition)) throw new IOException("This release format does not support distinct publication product revisions");
    }

    public boolean hasSharedRevision(MapDefinition definition) {
        return products.values().stream().allMatch(product -> product.encodedRevision() == definition.artifactRevision()
            && product.encodedTemplateId().equals(definition.worldTemplateId()));
    }

    public static PublicationProducts resolve(Manifest manifest, MapDefinition definition, byte[] bindings) throws IOException {
        var products = new EnumMap<ArtifactKind, ProductRef>(ArtifactKind.class);
        if (bindings == null) {
            if (manifest.artifacts().containsKey(ArtifactKind.OPTICAL)) {
                throw new IOException("Optical publication requires an encoded product binding");
            }
            for (var entry : manifest.artifacts().entrySet()) {
                if (revisioned(entry.getKey())) {
                    products.put(entry.getKey(), new ProductRef(entry.getKey(), entry.getValue(),
                        definition.worldTemplateId(), definition.artifactRevision()));
                }
            }
            return new PublicationProducts(products);
        }

        return resolve(definition, manifest.artifacts(), bindings);
    }

    public void requireIdentities(Map<ArtifactKind, ProductRef> expected) throws IOException {
        for (var entry : expected.entrySet()) {
            var actual = find(entry.getKey());
            if (actual == null || !actual.encodedTemplateId().equals(entry.getValue().encodedTemplateId())
                    || actual.encodedRevision() != entry.getValue().encodedRevision()) {
                throw new IOException("Publication product identity differs for " + entry.getKey());
            }
        }
    }

    public static byte[] bind(Map<ArtifactKind, Receipt> receipts, Map<ArtifactKind, ProductRef> products) throws IOException {
        var sorted = new EnumMap<ArtifactKind, Receipt>(ArtifactKind.class);
        sorted.putAll(receipts);
        var bytes = new ByteArrayOutputStream();
        try (var output = new DataOutputStream(bytes)) {
            output.writeInt(sorted.size());
            for (var entry : sorted.entrySet()) {
                var kind = entry.getKey();
                if (kind == ArtifactKind.MAP_DEFINITION) throw new IOException("Cannot bind a definition to its own receipt");
                output.writeUTF(kind.name());
                output.write(HexFormat.of().parseHex(entry.getValue().bindingDigest().hex()));
                if (revisioned(kind)) {
                    var product = products.get(kind);
                    if (product == null) throw new IOException("Missing encoded publication product identity for " + kind);
                    output.writeUTF(product.encodedTemplateId());
                    output.writeLong(product.encodedRevision());
                }
            }
        }
        return bytes.toByteArray();
    }

    public static PublicationProducts resolve(MapDefinition definition, Map<ArtifactKind, Receipt> receipts,
            byte[] bindings) throws IOException {
        var required = new HashSet<>(receipts.keySet());
        required.remove(ArtifactKind.MAP_DEFINITION);
        var products = new EnumMap<ArtifactKind, ProductRef>(ArtifactKind.class);
        try (var input = new DataInputStream(new ByteArrayInputStream(bindings))) {
            int count = input.readInt();
            if (count != required.size()) throw new IOException("Publication product inventory differs");
            for (int i = 0; i < count; i++) {
                var kind = ArtifactKind.valueOf(input.readUTF());
                if (!required.remove(kind)) throw new IOException("Unexpected publication product " + kind);
                var receipt = receipts.get(kind);
                var digest = HexFormat.of().formatHex(input.readNBytes(32));
                if (!digest.equals(receipt.bindingDigest().hex())) throw new IOException("Publication product receipt differs for " + kind);
                if (revisioned(kind)) {
                    String template = input.readUTF();
                    long revision = input.readLong();
                    if (!template.equals(definition.worldTemplateId()) || revision <= 0 || revision > definition.revision()) {
                        throw new IOException("Invalid encoded publication product identity for " + kind);
                    }
                    products.put(kind, new ProductRef(kind, receipt, template, revision));
                }
            }
            if (input.read() != -1) throw new IOException("Trailing publication product bindings");
        } catch (IllegalArgumentException failure) {
            throw new IOException("Invalid publication product binding", failure);
        }
        return new PublicationProducts(products);
    }

    public static boolean revisioned(ArtifactKind kind) {
        return switch (kind) {
            case MATCH_TEMPLATE, ACOUSTIC, NAVIGATION, OPTICAL -> true;
            case RUNTIME_PREP, MAP_DEFINITION -> false;
        };
    }
}
