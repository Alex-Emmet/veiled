package net.methanium.veiled.hosting.protocol;

import net.methanium.veiled.hosting.protocol.session.JoinCode;

import java.security.SecureRandom;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class JoinCodeTest {
    @Test void normalizesAliasesWithoutLosingLeadingZeroes() {
        assertEquals("1100", JoinCode.parse("lIoO").value());
        assertEquals("ABCD", JoinCode.parse("a-b c d").value());
        assertEquals("11", JoinCode.normalizeInput("iL"));
        assertEquals("0ABC", JoinCode.parse("0abc").value());
        assertEquals("", JoinCode.normalizeInput(" - "));
    }

    @Test void rejectsIncompleteExcessiveAndNonAsciiCodes() {
        for (String raw : new String[] {"ABC", "ABCDE", "U123", "ＡBCD", "ı123", "ß123", "ABC\n", "ABC\t"}) {
            assertThrows(IllegalArgumentException.class, () -> JoinCode.parse(raw), raw);
        }
        assertThrows(IllegalArgumentException.class, () -> new JoinCode("abcd"));
    }

    @Test void generatedCodesAreCanonical() {
        var random = new SecureRandom();
        for (int i = 0; i < 1024; i++) {
            var code = JoinCode.generate(random);
            assertEquals(code, JoinCode.parse(code.value()));
            assertFalse(code.value().matches(".*[ILOU].*"));
        }
    }
}
