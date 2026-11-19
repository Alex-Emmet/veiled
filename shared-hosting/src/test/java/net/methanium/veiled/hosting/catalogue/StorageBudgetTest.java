package net.methanium.veiled.hosting.catalogue;

import net.methanium.veiled.hosting.catalogue.archive.StorageBudget;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class StorageBudgetTest {
    @Test void budgetsDownloadExpansionAndReserveBeforeStarting() throws Exception {
        assertEquals(160,StorageBudget.requiredBeforeDownload(40,100,20));
        StorageBudget.require(160,160);
        assertThrows(StorageBudget.InsufficientStorageException.class,() -> StorageBudget.require(159,160));
        assertThrows(IllegalArgumentException.class,() -> StorageBudget.requiredBeforeDownload(40,0,20));
        assertThrows(ArithmeticException.class,() -> StorageBudget.requiredBeforeDownload(Long.MAX_VALUE,1,20));
    }
}
