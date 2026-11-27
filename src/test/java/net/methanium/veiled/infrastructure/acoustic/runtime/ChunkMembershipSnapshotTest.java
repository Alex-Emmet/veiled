package net.methanium.veiled.infrastructure.acoustic.runtime;

import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ChunkMembershipSnapshotTest {
    @Test void updatesRetainOldSnapshotsAndHandleEveryLongBit() {
        var empty = ChunkMembershipSnapshot.EMPTY;
        var first = empty.with(Long.MIN_VALUE, true).with(Long.MAX_VALUE, true).with(0, true).with(-1, true);
        var second = first.with(Long.MIN_VALUE, false).with(1, true);
        assertTrue(empty.isEmpty());
        assertEquals(Set.of(Long.MIN_VALUE, Long.MAX_VALUE, 0L, -1L), new HashSet<>(first));
        assertEquals(Set.of(Long.MAX_VALUE, 0L, -1L, 1L), new HashSet<>(second));
        assertFalse(second.contains(Long.MIN_VALUE));
        assertSame(first, first.with(0, true));
        assertSame(first, ChunkMembershipSnapshot.retain(first));
        assertThrows(UnsupportedOperationException.class, () -> first.remove(0L));
    }
}
