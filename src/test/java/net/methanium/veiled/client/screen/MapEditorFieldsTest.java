package net.methanium.veiled.client.screen;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class MapEditorFieldsTest {
    @Test void conflictsDependOnValuesRatherThanViewRevision() {
        assertFalse(new MapEditorFields.FieldDraft("local", "baseline", "baseline").conflicted());
        assertTrue(new MapEditorFields.FieldDraft("local", "baseline", "remote").conflicted());
        assertFalse(new MapEditorFields.FieldDraft("remote", "baseline", "remote").conflicted());
        assertFalse(new MapEditorFields.FieldDraft("local", "remote", "remote").conflicted());
    }

    @Test void tabLayoutReservesFixedHeaderAndFooterAtSupportedSizes() {
        for (int[] size : new int[][] { {320, 240}, {426, 240}, {640, 360}, {854, 480} }) {
            var layout = MapEditorLayout.calculate(size[0], size[1]);
            assertTrue(layout.header().bottom() <= layout.tabs().top());
            assertTrue(layout.tabs().bottom() <= layout.content().top());
            assertTrue(layout.content().bottom() <= layout.footer().top());
            assertTrue(layout.content().height() > 20);
            assertTrue(layout.footer().bottom() <= size[1]);
        }
    }
}
