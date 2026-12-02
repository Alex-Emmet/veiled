package net.methanium.veiled.infrastructure.navigation.storage;

import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;

final class FileNavigationSource implements NavigationSourceLease {
    private static final class Owner {
        final FileChannel file;
        final NavigationMetadata metadata;
        final NavigationValidationReceipt receipt;
        final PagedNavigationFile paged;
        final AutoCloseable packagePin;
        int references = 1;

        Owner(FileChannel file, NavigationMetadata metadata, NavigationValidationReceipt receipt, PagedNavigationFile paged,
                AutoCloseable packagePin) {
            this.file = file;
            this.metadata = metadata;
            this.receipt = receipt;
            this.paged = paged;
            this.packagePin = packagePin;
        }
    }

    private final Owner owner;
    private final AtomicBoolean open = new AtomicBoolean(true);

    FileNavigationSource(FileChannel file, NavigationMetadata metadata, NavigationValidationReceipt receipt, PagedNavigationFile paged,
            AutoCloseable packagePin) {
        this(new Owner(file, metadata, receipt, paged, packagePin));
    }

    private FileNavigationSource(Owner owner) { this.owner = owner; }

    @Override public NavigationMetadata metadata() { return owner.metadata; }
    @Override public NavigationValidationReceipt validationReceipt() { return owner.receipt; }
    @Override public PagedNavigationFile pagedFile() {
        if (!open.get()) throw new IllegalStateException("Navigation source lease closed");
        return owner.paged;
    }

    @Override public NavigationSourceLease retain() {
        synchronized (owner) {
            if (!open.get()) throw new IllegalStateException("Navigation source lease closed");
            var retained = new FileNavigationSource(owner);
            owner.references = Math.incrementExact(owner.references);
            return retained;
        }
    }

    @Override public byte[] read(long offset, int length) throws IOException {
        if (!open.get()) throw new IllegalStateException("Navigation source lease closed");
        Objects.checkFromIndexSize(offset, length, metadata().encodedBytes());
        var buffer = ByteBuffer.allocate(length);
        while (buffer.hasRemaining()) {
            if (owner.file.read(buffer, offset + buffer.position()) < 0)
                throw new EOFException("Navigation source ended during fragment read");
        }
        return buffer.array();
    }

    @Override public void close() {
        if (!open.compareAndSet(true, false)) return;
        synchronized (owner) {
            if (--owner.references != 0) return;
        }

        try (var pin = owner.packagePin; var file = owner.file) {
            // Close the file before releasing the installed source.
        } catch (Exception failure) {
            System.getLogger(FileNavigationSource.class.getName()).log(System.Logger.Level.WARNING,
                "Could not close navigation source", failure);
        }
    }
}
