package net.methanium.veiled.client.recap;

import java.security.MessageDigest;
import java.util.HexFormat;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RecapTransferTest {
    @Test void acceptsIdenticalDuplicatesAndOutOfOrderFragments() throws Exception {
        byte[] content = {1, 2, 3, 4, 5};
        String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        var transfer = new RecapTransfer("key", 1, 2, hash, 2, 5, 3, 3, 10, 0, 100);
        assertTrue(transfer.matchesHash(hash));
        assertFalse(transfer.matchesHash("0".repeat(64)));
        assertNull(transfer.accept("key", 1, hash, 1, new byte[] {4, 5}, 1, 2));
        assertNull(transfer.accept("key", 1, hash, 1, new byte[] {4, 5}, 2, 2));
        var sealed = transfer.accept("key", 1, hash, 0, new byte[] {1, 2, 3}, 3, 2);
        assertThrows(IllegalStateException.class,
            () -> transfer.accept("key", 1, hash, 0, new byte[] {1, 2, 3}, 4, 2));
        assertArrayEquals(content, sealed.assemble());
    }

    @Test void rejectsBadManifestsConflictsAndStaleConnections() {
        String hash = "0".repeat(64);
        assertThrows(IllegalArgumentException.class,
            () -> new RecapTransfer("key", 1, 2, hash, 3, 5, 3, 3, 10, 0, 100));
        var transfer = new RecapTransfer("key", 1, 2, hash, 2, 5, 3, 3, 10, 0, 100);
        transfer.accept("key", 1, hash, 0, new byte[] {1, 2, 3}, 1, 2);
        assertThrows(IllegalArgumentException.class,
            () -> transfer.accept("key", 1, hash, 0, new byte[] {1, 2, 4}, 2, 2));
        assertTrue(transfer.expired(3, 2));
        var stale = new RecapTransfer("key", 1, 2, hash, 2, 5, 3, 3, 10, 0, 100);
        assertTrue(stale.expired(1, 3));
        assertTrue(stale.expired(100, 2));
    }

    @Test void progressExtendsIdleDeadlineAndDuplicateDoesNot() {
        String hash = "0".repeat(64);
        var transfer = new RecapTransfer("key", 1, 2, hash, 3, 9, 3, 3, 10, 0, 100);
        transfer.accept("key", 1, hash, 0, new byte[] {1, 2, 3}, 70, 2);
        transfer.accept("key", 1, hash, 1, new byte[] {4, 5, 6}, 140, 2);
        transfer.accept("key", 1, hash, 1, new byte[] {4, 5, 6}, 210, 2);
        assertFalse(transfer.expired(239, 2));
        assertTrue(transfer.expired(240, 2));
    }

    @Test void rejectsWrongLengthAndHash() {
        String hash = "0".repeat(64);
        var wrongLength = new RecapTransfer("key", 1, 2, hash, 2, 5, 3, 3, 10, 0, 100);
        assertThrows(IllegalArgumentException.class,
            () -> wrongLength.accept("key", 1, hash, 1, new byte[] {4}, 1, 2));
        var wrongHash = new RecapTransfer("key", 1, 2, hash, 1, 3, 3, 3, 10, 0, 100);
        var sealed = wrongHash.accept("key", 1, hash, 0, new byte[] {1, 2, 3}, 1, 2);
        assertThrows(IllegalArgumentException.class, sealed::assemble);
        assertTrue(wrongHash.expired(2, 2));
    }
}
