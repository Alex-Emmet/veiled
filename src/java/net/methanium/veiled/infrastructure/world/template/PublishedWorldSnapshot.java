package net.methanium.veiled.infrastructure.world.template;

import net.methanium.veiled.infrastructure.world.storage.IoProgress;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.DigestInputStream;
import java.security.DigestOutputStream;
import java.util.HexFormat;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.hosting.catalogue.archive.PackagePaths;
import net.methanium.veiled.hosting.catalogue.archive.PackageScratch;
import net.methanium.veiled.hosting.catalogue.archive.SortedPathInventory;
import net.methanium.veiled.infrastructure.world.storage.FileTreeOps;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.map.publication.PublicationReceiptBinding;
import net.methanium.veiled.map.publication.PublicationRepository.Blob;
import net.methanium.veiled.map.publication.PublicationRepository.Compatibility;
import net.methanium.veiled.map.publication.PublicationRepository.Digest;
import net.methanium.veiled.map.publication.PublicationRepository.ValidatedArtifact;
import net.methanium.veiled.map.publication.PublicationRepository.Validator;

public final class PublishedWorldSnapshot {
    public static final String MEDIA_KIND = "application/vnd.veiled.world-snapshot";
    private static final int MAGIC = 0x56575331;
    private static final String VALIDATOR = "veiled.world-template-manifest.v1";
    private static final String SEALED_VALIDATOR = "veiled.world-template-manifest.v2";
    private static final int MAX_PATH = 512;

    private PublishedWorldSnapshot() {}

    public static Compatibility compatibility(String templateId, long artifactRevision, Digest worldSnapshot) {
        return compatibility(templateId, artifactRevision, worldSnapshot, VALIDATOR);
    }

    public static Compatibility sealedCompatibility(String templateId, long artifactRevision, Digest worldSnapshot) {
        return compatibility(templateId, artifactRevision, worldSnapshot, SEALED_VALIDATOR);
    }

    private static Compatibility compatibility(String templateId, long artifactRevision, Digest worldSnapshot, String validator) {
        var dependencies = PublicationReceiptBinding.digest(MEDIA_KIND, templateId, Long.toString(artifactRevision),
            worldSnapshot.hex());
        return new Compatibility(1, "veiled.world-snapshot.v1", dependencies, validator);
    }

    public static Digest sealedEditorIdentity(Path editorTree, String templateId, long artifactRevision,
            IoCancellation cancellation) throws IOException {
        // The inventory binds file names, lengths and hashes, including the stem and all dimension storage.
        String inventory = StreamedTemplateInventory.validate(editorTree, templateId, artifactRevision, false, cancellation);
        var digest = PackageHashes.sha256Digest();
        try (var index = new SortedPathInventory(String.CASE_INSENSITIVE_ORDER, cancellation::check)) {
            FileTreeOps.visit(editorTree, cancellation, path -> {
                if (!path.equals(editorTree) && Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
                    index.add(PackagePaths.relative(editorTree, path));
                }
            });
            try (var directories = index.finish();
                    var output = new DataOutputStream(new DigestOutputStream(OutputStream.nullOutputStream(), digest))) {
                output.writeUTF(inventory);
                for (String directory; (directory = directories.next()) != null;) output.writeUTF(directory);
            }
        } catch (IllegalArgumentException failure) {
            throw new IOException("Nonportable sealed editor world path", failure);
        }
        return new Digest(HexFormat.of().formatHex(digest.digest()));
    }

    // The two revision trees stay worker-owned until the repository installs the validated bytes.
    public static void capture(Path archive, Path editorTree, Path matchTree, String templateId, long artifactRevision,
            IoCancellation cancellation) throws IOException {
        TemplateManifest.validate(editorTree, templateId, artifactRevision, true, cancellation);
        TemplateManifest.validate(matchTree, templateId, artifactRevision, true, cancellation);
        try (var scratch = PackageScratch.track(archive.toAbsolutePath().getParent());
                var output = new DataOutputStream(new BufferedOutputStream(
                    scratch.open(archive, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)))) {
            output.writeInt(MAGIC);
            writeTree(output, editorTree, cancellation);
            writeTree(output, matchTree, cancellation);
        }
    }

    public static Validator validator(String templateId, long artifactRevision, Digest worldSnapshot,
            IoCancellation cancellation) {
        return validator(templateId, artifactRevision, compatibility(templateId, artifactRevision, worldSnapshot), null, cancellation);
    }

    public static Validator sealedValidator(String templateId, long artifactRevision, Digest worldSnapshot,
            Digest sealedEditor, IoCancellation cancellation) {
        return validator(templateId, artifactRevision, sealedCompatibility(templateId, artifactRevision, worldSnapshot),
            java.util.Objects.requireNonNull(sealedEditor), cancellation);
    }

    private static Validator validator(String templateId, long artifactRevision, Compatibility compatibility,
            Digest sealedEditor, IoCancellation cancellation) {
        return persisted -> {
            Path staging = Files.createTempDirectory(persisted.toAbsolutePath().getParent(), ".verify-world-");
            try {
                var hash = PackageHashes.sha256Digest();
                var editor = staging.resolve("editor");
                try (var input = new DigestInputStream(Files.newInputStream(persisted, LinkOption.NOFOLLOW_LINKS), hash);
                        var scratch = PackageScratch.track(staging)) {
                    read(input, editor, staging.resolve("match"), templateId, artifactRevision, scratch, cancellation);
                }
                var digest = new Digest(HexFormat.of().formatHex(hash.digest()));
                if (sealedEditor != null) requireSealedEditor(editor, templateId, artifactRevision, sealedEditor, cancellation);
                var result = sealedEditor == null
                    ? PublicationReceiptBinding.digest(VALIDATOR, compatibility.semanticDigest().hex(), digest.hex()) : sealedEditor;
                return new ValidatedArtifact(new Blob(digest, Files.size(persisted), MEDIA_KIND), compatibility, result);
            } finally {
                FileTreeOps.deleteTree(staging);
            }
        };
    }

    public static void requireSealedEditor(Path editorTree, String templateId, long artifactRevision, Digest expected,
            IoCancellation cancellation) throws IOException {
        if (!sealedEditorIdentity(editorTree, templateId, artifactRevision, cancellation).equals(expected)) {
            throw new IOException("Published world snapshot differs from the sealed editor world");
        }
    }

    // Both destinations must be new directories in staging owned by the caller.
    public static void read(InputStream source, Path editorTree, Path matchTree, String templateId, long artifactRevision,
            PackageScratch scratch, IoCancellation cancellation) throws IOException {
        var input = new DataInputStream(new BufferedInputStream(source));
        if (input.readInt() != MAGIC) throw new IOException("Unsupported world snapshot format");
        readTree(input, editorTree, scratch, cancellation);
        readTree(input, matchTree, scratch, cancellation);
        if (input.read() != -1) throw new IOException("Trailing world snapshot data");
        TemplateManifest.validate(editorTree, templateId, artifactRevision, true, cancellation);
        TemplateManifest.validate(matchTree, templateId, artifactRevision, true, cancellation);
    }

    private static void writeTree(DataOutputStream output, Path root, IoCancellation cancellation) throws IOException {
        try (var inventory = new SortedPathInventory(String.CASE_INSENSITIVE_ORDER, cancellation::check)) {
            FileTreeOps.visit(root, cancellation, path -> {
                if (!path.equals(root)) inventory.add(PackagePaths.relative(root, path));
            });
            try (var names = inventory.finish()) {
                byte[] buffer = new byte[64 * 1024];
                for (String name; (name = names.next()) != null;) {
                    cancellation.check();
                    Path path = PackagePaths.resolve(root, name);
                    var attributes = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                    if (!attributes.isDirectory() && !attributes.isRegularFile())
                        throw new IOException("Unsafe world snapshot entry: " + name);
                    output.writeUTF(name);
                    output.writeLong(attributes.isDirectory() ? -1 : attributes.size());
                    if (attributes.isRegularFile()) {
                        try (var input = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
                            copy(input, output, attributes.size(), buffer, cancellation);
                            if (input.read() != -1) throw new IOException("World snapshot entry grew during capture: " + name);
                        }
                    }
                }
                output.writeShort(0);
            }
        } catch (IllegalArgumentException failure) {
            throw new IOException("Nonportable world snapshot path", failure);
        }
    }

    private static void readTree(DataInputStream input, Path root, PackageScratch scratch, IoCancellation cancellation)
            throws IOException {
        Files.createDirectory(root);
        var previous = "";
        byte[] buffer = new byte[64 * 1024];
        for (;;) {
            cancellation.check();
            int length = input.readUnsignedShort();
            if (length == 0) return;
            if (length > MAX_PATH) throw new IOException("Oversized world snapshot path");
            byte[] pathBytes = new byte[length];
            input.readFully(pathBytes);
            String name = new String(pathBytes, StandardCharsets.US_ASCII);
            if (previous.compareToIgnoreCase(name) >= 0) throw new IOException("Unordered or duplicate world snapshot path");
            previous = name;
            Path path;
            try {
                path = PackagePaths.resolve(root, name);
            } catch (IllegalArgumentException failure) {
                throw new IOException("Invalid world snapshot path", failure);
            }
            long size = input.readLong();
            if (size == -1) {
                Files.createDirectory(path);
            } else if (size >= 0) {
                try (var output = scratch.open(path, size)) {
                    copy(input, output, size, buffer, cancellation);
                }
            } else {
                throw new IOException("Invalid world snapshot entry size");
            }
            cancellation.advance("snapshot", IoProgress.Unit.ENTRIES, 1);
        }
    }

    private static void copy(InputStream input, OutputStream output, long remaining, byte[] buffer, IoCancellation cancellation)
            throws IOException {
        while (remaining > 0) {
            cancellation.check();
            int count = input.read(buffer, 0, (int) Math.min(buffer.length, remaining));
            if (count < 0) throw new EOFException("Truncated world snapshot entry");
            output.write(buffer, 0, count);
            cancellation.advance("snapshot", IoProgress.Unit.BYTES, count);
            remaining -= count;
        }
    }
}
