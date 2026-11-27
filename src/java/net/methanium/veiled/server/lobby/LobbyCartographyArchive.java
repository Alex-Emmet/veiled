package net.methanium.veiled.server.lobby;

import net.methanium.veiled.server.lobby.inventory.LobbyArtifactIntegrityException;
import java.io.EOFException;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import net.methanium.veiled.hosting.catalogue.archive.CartographyArchiveRef;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.infrastructure.lifecycle.ResourceCleanup;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.network.codec.cartography.CartographyArchive;

public final class LobbyCartographyArchive {
    private LobbyCartographyArchive() {}

    public static CartographyArchive.Opened open(Path root, CartographyArchiveRef reference, IoCancellation cancellation)
            throws IOException {
        if (reference == null) return null;
        var source = new Source(FileChannel.open(reference.path(root), StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS));
        try {
            if (source.file().size() != reference.bytes()) {
                throw new LobbyArtifactIntegrityException("Lobby cartography archive length differs from its release");
            }
            var content = PackageHashes.inspect(Channels.newInputStream(source.file()), cancellation::check);
            if (content.byteLength() != reference.bytes() || !content.sha256().equals(reference.sha256())) {
                throw new LobbyArtifactIntegrityException("Lobby cartography archive differs from its release");
            }
            return CartographyArchive.openVerified(reference, source);
        } catch (IOException | RuntimeException | Error failure) {
            ResourceCleanup.closeAfterFailure(source, failure);
            throw failure;
        }
    }

    private record Source(FileChannel file) implements CartographyArchive.Source {
        @Override public void read(long offset, byte[] target, int start, int length) throws IOException {
            var buffer = ByteBuffer.wrap(target, start, length);
            while (buffer.hasRemaining()) {
                int count = file.read(buffer, offset);
                if (count < 0) throw new EOFException("Truncated lobby cartography archive");
                offset += count;
            }
        }

        @Override public void close() {
            try {
                file.close();
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
        }
    }
}
