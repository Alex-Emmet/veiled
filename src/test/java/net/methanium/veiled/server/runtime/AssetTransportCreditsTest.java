package net.methanium.veiled.server.runtime;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

final class AssetTransportCreditsTest {
    @Test
    void slowReceiverUsesOnlyItsOwnCreditsAfterTransportWriteCompletes() {
        var credits = new AssetTransportCredits<Object>(300, 100);
        var slow = new Object();
        var fast = new Object();

        var slowWrite = credits.reserve(slow, 100);
        assertNotNull(slowWrite);
        credits.written(slowWrite, true);
        assertNull(credits.reserve(slow, 1));

        for (int i = 0; i < 10; i++) {
            var fastWrite = credits.reserve(fast, 100);
            assertNotNull(fastWrite);
            credits.written(fastWrite, true);
            credits.acknowledge(fast, fastWrite);
        }

        assertNull(credits.reserve(slow, 1));
        credits.acknowledge(slow, slowWrite);
        assertNotNull(credits.reserve(slow, 100));
    }

    @Test
    void earlyAckCannotFreeInFlightWriteAndAddressCannotBeReused() {
        var credits = new AssetTransportCredits<Object>(100, 100);
        var original = new Object();
        var replacement = new Object();
        var receipt = credits.reserve(original, 100);
        assertNotNull(receipt);

        credits.acknowledge(replacement, receipt);
        credits.written(receipt, true);
        assertNull(credits.reserve(replacement, 1));

        credits.acknowledge(original, receipt);
        var newReceipt = credits.reserve(replacement, 100);
        assertNotNull(newReceipt);
        credits.acknowledge(replacement, receipt);
        credits.written(newReceipt, true);
        assertNull(credits.reserve(replacement, 1));
        credits.acknowledge(replacement, newReceipt);

        var earlyReceipt = credits.reserve(replacement, 100);
        assertNotNull(earlyReceipt);
        credits.acknowledge(replacement, earlyReceipt);
        assertNull(credits.reserve(replacement, 1));
        credits.written(earlyReceipt, true);
        assertNotNull(credits.reserve(replacement, 100));
    }

    @Test
    void disconnectKeepsGlobalCreditUntilPendingWriteFinishes() {
        var credits = new AssetTransportCredits<Object>(100, 100);
        var disconnected = new Object();
        var reconnected = new Object();

        var receipt = credits.reserve(disconnected, 100);
        assertNotNull(receipt);
        credits.retireClosed(connection -> connection == reconnected);
        assertNull(credits.reserve(reconnected, 1));

        credits.written(receipt, true);
        assertNotNull(credits.reserve(reconnected, 100));
    }
}
