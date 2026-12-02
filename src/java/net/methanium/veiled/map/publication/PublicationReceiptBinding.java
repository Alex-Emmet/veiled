package net.methanium.veiled.map.publication;

import static net.methanium.veiled.map.publication.PublicationRepository.*;

import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.security.DigestOutputStream;
import java.util.HexFormat;
import java.util.UUID;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.map.persistence.PathSourceRepository.Revision;

public final class PublicationReceiptBinding {
    public static Digest digest(String... values) {
        var hash = PackageHashes.sha256Digest();
        try (var output = new DataOutputStream(new DigestOutputStream(OutputStream.nullOutputStream(), hash))) {
            for (var value : values) output.writeUTF(value);
        } catch (IOException failure) {
            throw new IllegalArgumentException("Cannot encode publication receipt", failure);
        }
        return new Digest(HexFormat.of().formatHex(hash.digest()));
    }

    public static Receipt receipt(Intent intent, ArtifactKind kind, ValidatedArtifact artifact) {
        return receipt(intent.id(), intent.source(), intent.worldSnapshot(), kind, artifact);
    }

    public static Receipt receipt(UUID operation, Revision source, Digest worldSnapshot, ArtifactKind kind, ValidatedArtifact artifact) {
        var blob = artifact.blob();
        var compatibility = artifact.compatibility();
        var validationResult = artifact.validationResult();
        var receipt = digest("veiled.publication.receipt.v1", operation.toString(), source.mapId().toString(),
            Long.toString(source.ordinal()), worldSnapshot.hex(), kind.name(), blob.digest().hex(),
            Long.toString(blob.byteLength()), blob.mediaKind(), Integer.toString(compatibility.formatVersion()),
            compatibility.compilerIdentity(), compatibility.semanticDigest().hex(), compatibility.validatorIdentity(),
            validationResult.hex());
        return new Receipt(blob, compatibility, validationResult, receipt);
    }

    private PublicationReceiptBinding() {}
}
