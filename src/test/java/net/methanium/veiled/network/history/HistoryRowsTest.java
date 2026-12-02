package net.methanium.veiled.network.history;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Random;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class HistoryRowsTest {
    @Test
    void laterEditsKeepEarlierRootsAndInsertionOrder() {
        var random = new Random(41);
        var index = HistoryRows.<String>empty();
        var reference = new LinkedHashMap<UUID, String>();
        for (int entry = 0; entry < 400; entry++) {
            var key = new UUID(1, random.nextInt(150));
            var old = index;
            var oldValues = new ArrayList<>(reference.values());
            if (random.nextBoolean()) {
                var value = "row " + entry;
                reference.put(key, value);
                index = index.upserted(key, value);
            } else {
                reference.remove(key);
                index = index.removed(key);
            }
            assertEquals(oldValues, old);
            assertEquals(new ArrayList<>(reference.values()), index);
            assertSame(index, HistoryRows.freeze(index));
        }
    }

    @Test
    void appendingPreservesIndexedAccessToAnEarlierHead() {
        var root = HistoryRows.<Integer>empty();
        for (int ordinal = 0; ordinal < 1_024; ordinal++) root = root.appended(ordinal);
        var later = root.appended(1_024);
        assertEquals(1_024, root.size());
        assertEquals(517, root.get(517));
        assertEquals(1_024, later.getLast());
    }
}
