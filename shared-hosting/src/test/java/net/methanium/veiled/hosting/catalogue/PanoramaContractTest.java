package net.methanium.veiled.hosting.catalogue;

import net.methanium.veiled.hosting.catalogue.archive.PackageFile;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.hosting.catalogue.json.VersionedCatalogueJson;
import net.methanium.veiled.hosting.catalogue.panorama.PanoramaDescriptor;
import net.methanium.veiled.hosting.catalogue.panorama.PanoramaFace;
import net.methanium.veiled.hosting.catalogue.panorama.PanoramaLimits;
import net.methanium.veiled.hosting.catalogue.panorama.PanoramaManifest;
import net.methanium.veiled.hosting.catalogue.panorama.PanoramaManifestCodec;
import net.methanium.veiled.hosting.catalogue.panorama.PanoramaValidator;
import net.methanium.veiled.hosting.catalogue.release.InstalledMapSelection;
import net.methanium.veiled.hosting.catalogue.release.MapCompatibility;
import net.methanium.veiled.hosting.catalogue.release.MapPanoramaRef;
import net.methanium.veiled.hosting.catalogue.release.MapRelease;

import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class PanoramaContractTest {
    @TempDir Path temporary;

    @Test void canonicalAssetValidatesEveryFaceAndRejectsUndeclaredBytes() throws Exception {
        var manifest = asset();
        byte[] encoded = PanoramaManifestCodec.encode(manifest);
        String digest = PackageHashes.sha256(encoded);
        assertEquals(manifest, PanoramaValidator.validate(temporary, digest));
        Files.writeString(temporary.resolve("unreferenced.png"), "not declared");
        assertThrows(IOException.class, () -> PanoramaValidator.validate(temporary, digest));
    }

    @Test void imageStructureRejectsBadCrcTrailingDataAndWrongDimensions() throws Exception {
        asset();
        Path face = temporary.resolve("faces/px.png");
        byte[] original = Files.readAllBytes(face);
        var corrupt = original.clone(); corrupt[29] ^= 1; Files.write(face, corrupt);
        assertThrows(IOException.class, () -> PanoramaValidator.validatePng(face, PanoramaLimits.EDGE));
        Files.write(face, original); Files.write(face, new byte[]{0}, StandardOpenOption.APPEND);
        assertThrows(IOException.class, () -> PanoramaValidator.validatePng(face, PanoramaLimits.EDGE));
        Files.write(face, original);
        assertThrows(IOException.class, () -> PanoramaValidator.validatePng(face, 512));
    }

    @Test void strictReferenceRequiresNumericFiniteYawAndCanonicalHash() throws Exception {
        String hash = "a".repeat(64);
        for (String yaw : List.of("\"90\"", "1e100", "null", "NaN", "Infinity")) {
            assertThrows(IOException.class, () -> StrictJson.decode(StrictJson.parse(("{\"contentDigest\":\"" + hash
                + "\",\"initialYaw\":" + yaw + "}").getBytes(StandardCharsets.UTF_8)), MapPanoramaRef.class));
        }
        assertThrows(IOException.class, () -> StrictJson.decode(StrictJson.parse(("{\"contentDigest\":\"" + hash + "\"}").getBytes(StandardCharsets.UTF_8)), MapPanoramaRef.class));
        assertThrows(IOException.class, () -> StrictJson.parse(("{\"contentDigest\":\"" + hash + "\",\"initialYaw\":0,\"initialYaw\":90}").getBytes(StandardCharsets.UTF_8)));
        assertEquals(-90, new MapPanoramaRef(hash, 270).initialYaw());
        assertEquals(0, Float.floatToRawIntBits(new MapPanoramaRef(hash, -0f).initialYaw()));
    }

    @Test void v1NormalizationPreservesArchiveIdentityAndV2RejectsUnknownFields() throws Exception {
        var compatibility = new MapCompatibility("26.3", 9, 10, 2, "player", "build", "content", List.of("minecraft:overworld"));
        var selection = new InstalledMapSelection("a".repeat(64), "map", 4, "map", 3);
        var legacy = new MapRelease("release", "Map", "", 4, selection, 123, compatibility, null);
        var wire = VersionedCatalogueJson.releaseJson(legacy);
        assertFalse(wire.has("format")); assertFalse(wire.has("wireVersion")); assertFalse(wire.has("panorama"));
        assertEquals(legacy, VersionedCatalogueJson.decodeRelease(wire));
        assertEquals(selection, VersionedCatalogueJson.decodeRelease(wire).selection());
        var reference = new MapPanoramaRef("b".repeat(64), 90);
        var descriptor = new PanoramaDescriptor(reference, new PackageFile("payload/media/panoramas/" + reference.contentDigest() + "/manifest.json", 1024, reference.contentDigest()));
        var modern = new MapRelease("release2", "Map", "", 4, selection, 123, compatibility, null, descriptor, 2);
        wire = VersionedCatalogueJson.releaseJson(modern);
        assertEquals(modern, VersionedCatalogueJson.decodeRelease(wire));
        wire.addProperty("extra", "unrecognized");
        var invalid = wire;
        assertThrows(IOException.class, () -> VersionedCatalogueJson.decodeRelease(invalid));
    }

    private PanoramaManifest asset() throws IOException {
        Files.createDirectories(temporary.resolve("faces"));
        var image = new BufferedImage(PanoramaLimits.EDGE, PanoramaLimits.EDGE, BufferedImage.TYPE_INT_RGB);
        byte[] png;
        try (var output = new ByteArrayOutputStream()) {
            assertTrue(ImageIO.write(image, "png", output)); png = output.toByteArray();
        } finally { image.flush(); }
        var faces = new ArrayList<PanoramaFace>();
        for (var id : PanoramaManifest.FACE_ORDER) {
            String path = "faces/" + id.toLowerCase(Locale.ROOT) + ".png";
            Files.write(temporary.resolve(path), png);
            faces.add(new PanoramaFace(id, path, png.length, PackageHashes.sha256(png)));
        }
        var manifest = new PanoramaManifest(PanoramaManifest.FORMAT, PanoramaManifest.ENCODING, PanoramaManifest.CONVENTION, PanoramaLimits.EDGE, faces);
        Files.write(temporary.resolve("manifest.json"), PanoramaManifestCodec.encode(manifest));
        return manifest;
    }
}
