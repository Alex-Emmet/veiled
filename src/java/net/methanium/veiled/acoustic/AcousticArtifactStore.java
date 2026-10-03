package net.methanium.veiled.acoustic;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.Base64;

public final class AcousticArtifactStore {
    private final Path root;

    public AcousticArtifactStore(Path root) { this.root = root; }

    public boolean exists(String templateId, long revision) { return Files.isRegularFile(path(templateId, revision)); }

    public AcousticTopology load(String templateId, long revision) {
        try (var input = Files.newInputStream(path(templateId, revision))) {
            return AcousticTopologyCodec.read(input);
        } catch (IOException failure) {
            throw new IllegalStateException("Could not load acoustics " + templateId + "@" + revision, failure);
        }
    }

    public void save(String templateId, long revision, AcousticTopology topology) {
        Path target = path(templateId, revision);
        Path staging = target.resolveSibling(target.getFileName() + ".tmp");
        try {
            Files.createDirectories(target.getParent());
            try (var output = Files.newOutputStream(staging)) { AcousticTopologyCodec.write(output, topology); }
            try { Files.move(staging, target, StandardCopyOption.ATOMIC_MOVE); }
            catch (AtomicMoveNotSupportedException ignored) { Files.move(staging, target, StandardCopyOption.REPLACE_EXISTING); }
        } catch (IOException failure) {
            try { Files.deleteIfExists(staging); }
            catch (IOException cleanup) { failure.addSuppressed(cleanup); }
            throw new IllegalStateException("Could not publish acoustics " + templateId + "@" + revision, failure);
        }
    }

    public void delete(String templateId, long revision) {
        try { Files.deleteIfExists(path(templateId, revision)); }
        catch (IOException failure) { throw new IllegalStateException("Could not delete acoustic artifact", failure); }
    }

    private Path path(String templateId, long revision) {
        String encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(templateId.getBytes(StandardCharsets.UTF_8));
        return root.resolve(encoded).resolve("revisions").resolve(revision + ".bin");
    }
}
