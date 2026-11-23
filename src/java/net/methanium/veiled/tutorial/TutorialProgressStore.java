package net.methanium.veiled.tutorial;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import com.google.gson.Strictness;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.DigestInputStream;
import java.util.HexFormat;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;
import net.methanium.veiled.tutorial.TutorialLoadResult.InvalidReason;

final class TutorialProgressStore {
    static final int MAX_CHECKPOINT_BYTES = 256 * 1024;
    private final Path directory;
    private final CheckpointMove preserveMove;
    private final Gson json = new GsonBuilder().setStrictness(Strictness.STRICT).create();
    private volatile boolean established;

    private record CheckpointFields(UUID playerId, String tutorialId, String contentVersion, TutorialProgress.Disposition disposition,
            Set<String> completedSteps, String checkpointId) {}

    @FunctionalInterface
    interface CheckpointMove {
        void replace(Path temporary, Path target) throws IOException;
    }

    TutorialProgressStore(Path directory) { this(directory, DurableFiles::replace); }

    TutorialProgressStore(Path directory, CheckpointMove preserveMove) {
        this.directory = directory;
        this.preserveMove = preserveMove;
    }

    TutorialLoadResult load(UUID playerId) {
        Path target = file(playerId);
        try (var input = Files.newInputStream(target, LinkOption.NOFOLLOW_LINKS)) {
            established = true;
            return read(playerId, input);
        } catch (NoSuchFileException missing) {
            try {
                checkDirectory();
                return new TutorialLoadResult.Missing();
            } catch (IOException unavailable) {
                return new TutorialLoadResult.Unavailable(unavailable);
            }
        } catch (IOException unavailable) {
            return new TutorialLoadResult.Unavailable(unavailable);
        }
    }

    TutorialLoadResult read(UUID playerId, InputStream input) throws IOException {
        byte[] bytes = input.readNBytes(MAX_CHECKPOINT_BYTES + 1);
        return bytes.length > MAX_CHECKPOINT_BYTES
            ? new TutorialLoadResult.Invalid(InvalidReason.TOO_LARGE, null)
            : decode(playerId, bytes);
    }

    private TutorialLoadResult decode(UUID playerId, byte[] bytes) {
        CheckpointFields fields;
        try {
            String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
            fields = json.fromJson(text, CheckpointFields.class);
        } catch (JsonParseException | CharacterCodingException malformed) {
            return invalid(InvalidReason.MALFORMED, bytes);
        }
        if (fields == null || fields.playerId() == null || fields.disposition() == null || fields.completedSteps() == null
                || fields.completedSteps().stream().anyMatch(Objects::isNull)) {
            return invalid(InvalidReason.MALFORMED, bytes);
        }
        if (!playerId.equals(fields.playerId())) return invalid(InvalidReason.IDENTITY_MISMATCH, bytes);
        TutorialProgress progress;
        try {
            progress = new TutorialProgress(fields.playerId(), fields.tutorialId(), fields.contentVersion(), fields.disposition(),
                fields.completedSteps(), fields.checkpointId());
        } catch (IllegalArgumentException malformed) {
            return invalid(InvalidReason.MALFORMED, bytes);
        }
        var lesson = TutorialLessonRegistry.resolve(progress.tutorialId(), progress.contentVersion());
        if (lesson != null && progress.disposition().blocksAdmission() && lesson.resume(progress) == null) {
            return invalid(InvalidReason.INVALID_CHECKPOINT, bytes);
        }
        return new TutorialLoadResult.Loaded(progress);
    }

    void save(TutorialProgress progress) throws IOException {
        checkDirectory();
        DurableFiles.writeUtf8(file(progress.playerId()), json.toJson(progress));
        established = true;
    }

    String preserveInvalid(UUID playerId, TutorialLoadResult.Invalid expected) throws IOException {
        if (!expected.equals(load(playerId))) throw new IOException("Tutorial checkpoint changed before preservation");
        Path original = file(playerId);
        Path temporary = Files.createTempFile(directory, playerId + ".preserved-", ".tmp");
        try (Closeable removeTemporary = () -> Files.deleteIfExists(temporary)) {
            String digest;
            try (var input = new DigestInputStream(Files.newInputStream(original, LinkOption.NOFOLLOW_LINKS), PackageHashes.sha256Digest());
                    var output = Files.newOutputStream(temporary)) {
                input.transferTo(output);
                digest = HexFormat.of().formatHex(input.getMessageDigest().digest());
            }
            if (expected.digest() != null && !expected.digest().equals(digest)) {
                throw new IOException("Tutorial checkpoint changed during preservation");
            }
            String temporaryName = temporary.getFileName().toString();
            Path preserved = temporary.resolveSibling(temporaryName.substring(0, temporaryName.length() - 4) + ".json");
            preserveMove.replace(temporary, preserved);
            if (!Objects.equals(digest, digest(original))) throw new IOException("Tutorial checkpoint changed after preservation");
            return digest;
        }
    }

    void confirmReplacement(UUID playerId) throws IOException {
        DurableFiles.forceFile(file(playerId));
        DurableFiles.forceDirectory(directory);
    }

    boolean matchesPreserved(UUID playerId, String digest) throws IOException {
        return digest.equals(digest(file(playerId)));
    }

    private void checkDirectory() throws IOException {
        try {
            var attributes = Files.readAttributes(directory, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (!attributes.isDirectory()) throw new IOException("Tutorial progress path is not a directory: " + directory);
            established = true;
        } catch (NoSuchFileException missing) {
            if (established) throw new IOException("Established tutorial progress directory is missing: " + directory, missing);
        }
    }

    private Path file(UUID playerId) { return directory.resolve(playerId + ".json"); }

    private static TutorialLoadResult.Invalid invalid(InvalidReason reason, byte[] bytes) {
        return new TutorialLoadResult.Invalid(reason, HexFormat.of().formatHex(PackageHashes.sha256Digest().digest(bytes)));
    }

    private static String digest(Path file) throws IOException {
        try (var input = new DigestInputStream(Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS), PackageHashes.sha256Digest())) {
            input.transferTo(java.io.OutputStream.nullOutputStream());
            return HexFormat.of().formatHex(input.getMessageDigest().digest());
        }
    }
}
