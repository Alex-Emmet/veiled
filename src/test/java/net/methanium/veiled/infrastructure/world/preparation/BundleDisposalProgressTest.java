package net.methanium.veiled.infrastructure.world.preparation;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class BundleDisposalProgressTest {
    @Test void independentReadersProgressWhileFailedReaderKeepsBackingPin() throws Exception {
        var acoustic = new AtomicInteger();
        var navigation = new AtomicInteger();
        var cartography = new AtomicInteger();
        var pin = new AtomicInteger();
        var progress = new BundleDisposalProgress(() -> {
            if (acoustic.incrementAndGet() == 1) throw new IOException("reader busy");
        }, navigation::incrementAndGet, cartography::incrementAndGet, pin::incrementAndGet);
        assertThrows(IOException.class, progress::close);
        assertEquals(1, navigation.get());
        assertEquals(1, cartography.get());
        assertEquals(0, pin.get());
        progress.close();
        progress.close();
        assertEquals(2, acoustic.get());
        assertEquals(1, navigation.get());
        assertEquals(1, cartography.get());
        assertEquals(1, pin.get());
    }

    @Test void failedPinDoesNotRepeatSuccessfulReaderCloses() throws Exception {
        var reader = new AtomicInteger();
        var pin = new AtomicInteger();
        var progress = new BundleDisposalProgress(reader::incrementAndGet, null, null, () -> {
            if (pin.incrementAndGet() == 1) throw new IllegalStateException("pin busy");
        });
        assertThrows(IllegalStateException.class, progress::close);
        progress.close();
        assertEquals(1, reader.get());
        assertEquals(2, pin.get());
    }
}
