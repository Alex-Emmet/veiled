package net.methanium.veiled.client.screen.cartography.support;

import net.methanium.veiled.client.screen.*;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.Set;
import net.methanium.veiled.map.cartography.CartographyFixtures;
import org.junit.jupiter.api.Test;

class CartographyEditorOverlaysTest {
    @Test
    void visibilityFiltersAndCacheTracksSourceContent() {
        var overlays = new CartographyEditorOverlays();
        var source = CartographyFixtures.book().page("base");
        var options = new CartographyEditorOverlays.Options(false, false, false, false, Set.of());

        var hidden = overlays.visiblePage(source, 1, options);
        assertEquals(0, hidden.drawing().pixels().tiles().size());
        assertEquals(0, hidden.drawing().elements().size());
        assertEquals(0, hidden.hotspots().size());
        assertSame(hidden, overlays.visiblePage(source, 1, options));

        var changedSource = CartographyFixtures.page("base");
        var changed = overlays.visiblePage(changedSource, 1, options);
        assertNotSame(hidden, changed);
        assertEquals(source.width(), changed.width());
    }

    @Test
    void hiddenLabelCategoriesDoNotHideOtherLabels() {
        var overlays = new CartographyEditorOverlays();
        var source = CartographyFixtures.book().page("base");
        var visible = overlays.visiblePage(source, 1,
            new CartographyEditorOverlays.Options(true, true, true, false, Set.of("settlement")));

        assertEquals(source.drawing().pixels(), visible.drawing().pixels());
        assertEquals(source.drawing().elements(), visible.drawing().elements());
        assertEquals(source.hotspots(), visible.hotspots());
    }
}
