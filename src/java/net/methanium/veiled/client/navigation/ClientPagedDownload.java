package net.methanium.veiled.client.navigation;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationFragmentLayout;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationTransferData;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationBytes;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;

final class ClientPagedDownload implements AutoCloseable {
    private final ClientNavigationCache cache;
    private final String hash;
    private final byte[] header;
    private final long length;
    private Path staging;

    ClientPagedDownload(ClientNavigationCache cache, String hash, byte[] header, long length) {
        this.cache = cache;
        this.hash = hash;
        this.header = header;
        this.length = length;
    }

    int pageLength(long page) {
        return NavigationFragmentLayout.length(length, NavigationTransferData.PRELOAD_PAGE_BYTES, page);
    }

    PagedNavigationFile append(long page, NavigationBytes bytes, IoCancellation cancellation) throws IOException {
        long offset = NavigationFragmentLayout.offset(length, NavigationTransferData.PRELOAD_PAGE_BYTES, page);
        if (bytes.length() != pageLength(page)) throw new IOException("Wrong navigation preload page length");
        cancellation.check();
        if (staging == null) staging = cache.createPagedStaging();
        try (var file = FileChannel.open(staging, StandardOpenOption.WRITE)) {
            if (file.size() != offset) throw new IOException("Navigation preload pages are out of order");
            file.position(offset);
            bytes.write(file, cancellation::check);
        }

        return offset + bytes.length() == length ? cache.installPaged(staging, hash, header, length, cancellation) : null;
    }

    @Override public void close() throws IOException {
        if (staging != null) Files.deleteIfExists(staging);
    }
}
