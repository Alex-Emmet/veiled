package net.methanium.veiled.client.voice;

import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ObserverVoiceFilterTest {
    @Test void framesAreCopiedFilteredAndResetPerChannel() {
        var filter = new ObserverVoiceFilter();
        var first = UUID.randomUUID();
        var second = UUID.randomUUID();
        short[] input = {10000, -10000, 10000};
        short[] output = filter.process(first, input, .3, .3);
        assertNotSame(input, output);
        assertArrayEquals(new short[]{10000, -10000, 10000}, input);
        assertArrayEquals(new short[]{3000, 1200, 1740}, output);
        assertArrayEquals(output, filter.process(second, input, .3, .3));
        filter.forget(first);
        assertArrayEquals(input, filter.process(first, input, 1, 1));
        filter.retain(Set.of(first));
        assertArrayEquals(output, filter.process(second, input, .3, .3));
        filter.clear();
        assertArrayEquals(output, filter.process(first, input, .3, .3));
        filter.clear();
        assertArrayEquals(new short[]{Short.MAX_VALUE, Short.MIN_VALUE},
            filter.process(first, new short[]{Short.MAX_VALUE, Short.MIN_VALUE}, 1, 1));
        assertNull(filter.process(first, null, 1, 1));
        short[] empty = {};
        assertSame(empty, filter.process(first, empty, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> filter.process(first, input, 0, 1));
    }
}
