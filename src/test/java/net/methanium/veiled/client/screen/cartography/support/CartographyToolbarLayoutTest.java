package net.methanium.veiled.client.screen.cartography.support;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.client.screen.widgets.UiRect;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.ArrayList;
import org.junit.jupiter.api.Test;

class CartographyToolbarLayoutTest {
    private static boolean intersects(UiRect a, UiRect b) {
        return a.left() < b.right() && a.right() > b.left()
            && a.top() < b.bottom() && a.bottom() > b.top();
    }

    @Test
    void visibleToolbarButtonsDoNotOverlapOrLeaveTheScreen() {
        for (int width : new int[] {320, 480, 700, 980, 1280}) {
            for (boolean hasDrafts : new boolean[] {false, true}) {
                var layout = CartographyToolbarLayout.calculate(width, hasDrafts);
                var rectangles = new ArrayList<UiRect>();
                rectangles.add(layout.back());
                rectangles.add(layout.undo());
                rectangles.add(layout.redo());
                rectangles.add(layout.fitOrMore());
                rectangles.add(layout.saveDraft());
                rectangles.add(layout.publish());
                if (layout.localDrafts() != null) rectangles.add(layout.localDrafts());
                for (int i = 0; i < rectangles.size(); i++) {
                    UiRect rectangle = rectangles.get(i);
                    assertTrue(rectangle.left() >= 0 && rectangle.right() <= width,
                        "Control outside screen at width " + width);
                    for (int j = i + 1; j < rectangles.size(); j++) {
                        assertFalse(intersects(rectangle, rectangles.get(j)),
                            "Overlapping controls at width " + width);
                    }
                }
            }
        }
    }
}
