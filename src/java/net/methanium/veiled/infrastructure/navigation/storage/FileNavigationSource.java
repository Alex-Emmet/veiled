package net.methanium.veiled.infrastructure.navigation.storage;

import java.nio.channels.FileChannel;
import java.util.concurrent.atomic.AtomicBoolean;
import net.methanium.veiled.infrastructure.navigation.direction.DirectionFile;

final class FileNavigationSource implements NavigationSourceLease {
    private static final class Owner {
        final NavigationMetadata metadata;
        final NavigationValidationReceipt receipt;
        final DirectionFile directions;
        final NavigationSourceDisposal disposal;
        int references = 1;

        Owner(FileChannel file, NavigationMetadata metadata, NavigationValidationReceipt receipt, DirectionFile directions,
                AutoCloseable packagePin) {
            this.metadata = metadata;
            this.receipt = receipt;
            this.directions = directions;
            disposal = new NavigationSourceDisposal(file, packagePin);
        }
    }

    private final Owner owner;
    private final AtomicBoolean open = new AtomicBoolean(true);

    FileNavigationSource(FileChannel file, NavigationMetadata metadata, NavigationValidationReceipt receipt, DirectionFile directions,
            AutoCloseable packagePin) {
        this(new Owner(file, metadata, receipt, directions, packagePin));
    }

    private FileNavigationSource(Owner owner) { this.owner = owner; }

    @Override public NavigationMetadata metadata() { return owner.metadata; }
    @Override public NavigationValidationReceipt validationReceipt() { return owner.receipt; }
    @Override public DirectionFile directions() {
        if (!open.get()) throw new IllegalStateException("Navigation source lease closed");
        return owner.directions;
    }

    @Override public NavigationSourceLease retain() {
        synchronized (owner) {
            if (!open.get()) throw new IllegalStateException("Navigation source lease closed");
            var retained = new FileNavigationSource(owner);
            owner.references = Math.incrementExact(owner.references);
            return retained;
        }
    }

    @Override public void close() {
        synchronized (owner) {
            if (open.compareAndSet(true, false)) owner.references--;
            if (owner.references != 0) return;
            try {
                owner.disposal.close();
            } catch (Exception failure) {
                throw new IllegalStateException("Navigation source disposal incomplete", failure);
            }
        }
    }
}
