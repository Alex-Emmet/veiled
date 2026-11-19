package net.methanium.veiled.client.screen.cartography.viewer;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class EmbeddedReferenceLayoutTest {
    @Test
    void longWarningKeepsAnEntryAndPaginationSeparate() {
        var layout = PublishedCartographyBrowser.bodyLayout(120, 9, 12);
        assertEquals(1, layout.capacity());
        assertEquals(1, layout.warningLines());
        assertTrue(40 + 24 + 9 <= layout.listBottom());
        assertTrue(layout.listBottom() <= layout.warningTop());
        assertTrue(layout.warningTop() + layout.warningLines() * 9 <= 96);
    }

    @Test
    void tallerBodyShowsMoreWarningLinesWithoutHidingEntries() {
        var layout = PublishedCartographyBrowser.bodyLayout(180, 9, 12);
        assertTrue(layout.warningLines() > 1);
        assertTrue(layout.capacity() > 0);
        assertTrue(40 + 24 + 9 <= layout.listBottom());
    }

    @Test
    void mapSidebarFitsACompactPageRowAndDoesNotCoverViewport() {
        var layout = CartographyViewerLayout.computeInBody(320, 120, true);
        assertEquals(8, layout.window().top());
        assertEquals(112, layout.window().bottom());
        assertTrue(layout.pages().height() >= 16 + 22 + 4);
        assertTrue(layout.pages().right() <= layout.viewport().left());
        assertTrue(layout.viewport().width() > 0);
        assertTrue(layout.window().top() + 34 + 20 <= layout.window().bottom() - 26);
    }
}
