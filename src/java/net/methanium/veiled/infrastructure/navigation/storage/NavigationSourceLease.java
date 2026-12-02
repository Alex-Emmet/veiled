package net.methanium.veiled.infrastructure.navigation.storage;

import java.io.IOException;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;

public interface NavigationSourceLease extends AutoCloseable {
    NavigationMetadata metadata();
    NavigationValidationReceipt validationReceipt();
    default PagedNavigationFile pagedFile() { return null; }
    NavigationSourceLease retain();
    byte[] read(long offset, int length) throws IOException;
    @Override void close();
}
