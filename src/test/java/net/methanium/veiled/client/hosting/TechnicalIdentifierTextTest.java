package net.methanium.veiled.client.hosting;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import net.methanium.veiled.client.presentation.TechnicalIdentifierText;
import net.methanium.veiled.hosting.catalogue.release.MapContentProfile;
import org.junit.jupiter.api.Test;

class TechnicalIdentifierTextTest {
    @Test void keepsShortValuesUnchanged() {
        var value = TechnicalIdentifierText.compact("abcd", 9);
        assertEquals("abcd", value.compact());
        assertEquals("abcd", value.full());
    }

    @Test void abbreviatesDigestButCopiesCompleteStructuredValue() {
        String full = MapContentProfile.PREFIX + "0123456789abcdef";
        var value = TechnicalIdentifierText.contentDigest(full, 9);
        assertEquals("0123…cdef", value.compact());
        assertEquals(full, value.full());
    }

    @Test void budgetsCodePointsWithoutSplittingSurrogatePairs() {
        String full = "A\uD83D\uDE00BCDEFGHIJ";
        var value = TechnicalIdentifierText.compact(full, 5);
        assertEquals("A\uD83D\uDE00…IJ", value.compact());
        assertEquals(5, value.compact().codePointCount(0, value.compact().length()));
        assertEquals(full, value.full());
    }

    @Test void rejectsAnUnusableBudget() {
        assertThrows(IllegalArgumentException.class,
            () -> TechnicalIdentifierText.compact("abcdef", 2));
    }
}
