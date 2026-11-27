package net.methanium.veiled.map.authoring;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import net.methanium.veiled.map.cartography.CartographyFixtures;
import net.methanium.veiled.map.cartography.editing.CartographyEdits;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.map.cartography.model.CartographyPageSection;
import net.methanium.veiled.map.cartography.model.CartographyRows;
import net.methanium.veiled.map.cartography.model.CartographyWeight;
import net.methanium.veiled.map.cartography.model.MapDrawing;
import net.methanium.veiled.map.cartography.model.MapElement;
import net.methanium.veiled.map.cartography.model.MapPage;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import org.junit.jupiter.api.Test;

final class HistoryAccountingTest {
    @Test
    void pageReplacementRetainsUnchangedHistorySections() {
        var first = CartographyFixtures.page("first");
        var second = CartographyFixtures.page("second");
        var original = new CartographyDefinition("first", false, CartographyDefinition.PageFallback.BASE_PAGE, List.of(first, second));
        var replacement = CartographyEdits.rename(first, first.displayName() + " changed");
        var edited = CartographyEdits.replacePage(original, replacement);
        var prior = assertInstanceOf(CartographyPageSection.Branch.class, original.indexedPages().section());
        var next = assertInstanceOf(CartographyPageSection.Branch.class, edited.indexedPages().section());
        assertSame(prior.right(), next.right());
        assertSame(first, original.page("first"));
        assertSame(replacement, edited.page("first"));

        var history = new HistorySizes.CartographyHistory();
        try (var originalLease = history.retain(original); var editLease = history.retain(edited)) {
            assertEquals(HistorySizes.cartography(original) + HistorySizes.cartography(edited) - prior.right().admissionBytes(),
                history.bytes());
        }
        assertEquals(0, history.bytes());
    }

    @Test
    void metadataHistoryAndUndoNeverDecodeUnchangedOverlays() {
        var original = CartographyFixtures.page("base");
        var unreadable = new CartographyRows<MapElement>(MapElement::id) {
            @Override public int size() { return 100; }
            @Override public MapElement get(int index) { throw new AssertionError("Overlay decoded"); }
        };
        var page = new MapPage(original.id(), original.displayName(), original.width(), original.height(),
            original.projection(), new MapDrawing(original.drawing().pixels(), unreadable), List.of(), List.of());
        var book = new CartographyDefinition("base", false, CartographyDefinition.PageFallback.BASE_PAGE, List.of(page));
        var draft = new MapDraft("test", "Original", "test", new CircularPlayArea(0, 0, 10));
        draft.setCartography(book);
        var document = new MapEditorDocument(draft);

        assertTrue(document.mutate(candidate -> candidate.setDisplayName("Changed")));
        assertTrue(document.historyBytes() >= unreadable.accountingWeight().admissionBytes());
        assertTrue(document.undo());
        assertEquals("Original", document.draft().displayName());
        assertTrue(document.redo());
        assertEquals("Changed", document.draft().displayName());
    }

    @Test
    void storageBlockAccountingDoesNotReadRows() {
        var rows = new java.util.AbstractList<MapElement>() {
            @Override public int size() { return 32; }
            @Override public MapElement get(int index) { throw new AssertionError("Block decoded"); }
        };
        var retained = CartographyRows.fromStorageBlocks(List.of(rows), MapElement::id);

        assertEquals(32, retained.accountingWeight().rows());
        assertTrue(retained.accountingWeight().admissionBytes() > 0);
        assertEquals(retained.accountingWeight(), CartographyRows.freeze(retained).accountingWeight());
    }

    @Test
    void invalidAndOverflowingWeightsFailRatherThanUnderchargeHistory() {
        assertThrows(IllegalArgumentException.class, () -> new CartographyWeight(-1, 0, 0));
        assertThrows(ArithmeticException.class,
            () -> new CartographyWeight(Long.MAX_VALUE, 0, 0).plus(new CartographyWeight(1, 0, 0)));
        assertThrows(ArithmeticException.class, () -> new CartographyWeight(0, Long.MAX_VALUE, 0).admissionBytes());
    }
}
