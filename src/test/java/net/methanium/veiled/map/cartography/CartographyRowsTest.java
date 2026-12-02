package net.methanium.veiled.map.cartography;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.stream.IntStream;
import net.methanium.veiled.map.cartography.model.CartographyRows;
import org.junit.jupiter.api.Test;

final class CartographyRowsTest {
    @Test
    void anEditReadsOnlyItsBlockAndKeepsOriginalRowsAddressable() {
        var source = new CountingRows();
        var edited = source.edit(64, 1000);

        assertTrue(source.reads <= 33);
        assertEquals(64, source.get(64));
        assertEquals(1000, edited.get(64));
        assertEquals(65, edited.get(65));
        assertEquals(511, edited.getLast());
    }

    @Test
    void removalsAcrossBlocksAndAppendPreserveOrderAndSourceOwnership() {
        var input = new ArrayList<>(IntStream.range(0, 96).boxed().toList());
        var original = CartographyRows.freeze(input);
        var edited = original.edit(31, null).edit(31, null).edit(94, 200);
        input.clear();
        var expected = IntStream.range(0, 96).filter(row -> row != 31 && row != 32).boxed().toList();

        assertEquals(96, original.size());
        assertEquals(expected, edited.subList(0, 94));
        assertEquals(200, edited.getLast());
        assertSame(edited, edited.edit(94, 200));
        assertSame(edited, CartographyRows.freeze(edited));
    }

    @Test
    void identityLookupUsesTheSourceIndexAfterEditingSeparateBlocks() {
        var source = new CountingRows();
        var edited = source.edit(31, null).edit(31, 1000);
        int readsBeforeLookup = source.reads;

        assertEquals(499, edited.indexOfId("row_500"));
        assertEquals(31, edited.indexOfId("row_1000"));
        assertEquals(-1, edited.indexOfId("row_32"));
        assertEquals(readsBeforeLookup, source.reads);
    }

    private static final class CountingRows extends CartographyRows<Integer> {
        private int reads;

        CountingRows() {
            super(row -> "row_" + row);
        }

        @Override protected int indexOfId(String id, int start, int end) {
            int row = Integer.parseInt(id.substring("row_".length()));
            return row >= start && row < end ? row : -1;
        }

        @Override public Integer get(int index) {
            reads++;
            return index;
        }

        @Override public int size() {
            return 512;
        }
    }
}
