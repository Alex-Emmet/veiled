package net.methanium.veiled.client.diagnostics;

import static org.junit.jupiter.api.Assertions.*;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class UiOpenTimingsTest {
    @Test void recordsFirstMarksAndOnlyKnownIntervals() {
        var clock = new AtomicLong(100);
        var timings = new UiOpenTimings(clock::get);
        assertTrue(timings.measurements().isEmpty());
        clock.set(110); timings.mark(UiOpenTimings.Milestone.REQUEST_SENT);
        clock.set(130); timings.mark(UiOpenTimings.Milestone.RESPONSE_ACCEPTED);
        clock.set(150); timings.mark(UiOpenTimings.Milestone.BACKGROUND_EXTRACTED);
        clock.set(170); timings.mark(UiOpenTimings.Milestone.CONTENT_EXTRACTED);
        clock.set(190); timings.mark(UiOpenTimings.Milestone.CONTENT_EXTRACTED);
        var measurements = timings.measurements();
        assertEquals(10L, measurements.get("input_to_request_nanos"));
        assertEquals(70L, measurements.get("input_to_content_nanos"));
        assertEquals(20L, measurements.get("request_to_response_nanos"));
        assertEquals(20L, measurements.get("background_to_content_nanos"));
        assertFalse(measurements.containsKey("input_to_menu_nanos"));
    }
    @Test void rejectsBackwardsClock() {
        var clock = new AtomicLong(100);
        var timings = new UiOpenTimings(clock::get);
        clock.set(90);
        assertThrows(IllegalStateException.class, () -> timings.mark(UiOpenTimings.Milestone.SCREEN_INSTALLED));
    }
}
