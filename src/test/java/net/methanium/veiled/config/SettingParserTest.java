package net.methanium.veiled.config;

import net.methanium.veiled.config.settings.SettingParser;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class SettingParserTest {
    @Test void parsesTicksAndCompoundDurations() {
        assertEquals(7_800, SettingParser.ticks("6m30s"));
        assertEquals(600, SettingParser.ticks("30s"));
        assertEquals(42, SettingParser.ticks("42"));
        assertEquals(7, SettingParser.ticks("7t"));
    }

    @Test void rejectsGapsAndOverflow() {
        assertThrows(IllegalArgumentException.class, () -> SettingParser.ticks("1m 2s"));
        assertThrows(ArithmeticException.class, () -> SettingParser.ticks("9223372036854775807m"));
    }
}
