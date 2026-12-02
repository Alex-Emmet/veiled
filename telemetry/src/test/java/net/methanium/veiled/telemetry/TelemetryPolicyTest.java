package net.methanium.veiled.telemetry;

import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TelemetryPolicyTest {
    @Test void validatesTheDestinationUsedByTheLivePolicy() {
        String destination = "https://key@example.invalid:65535/prefix_one/prefix-two/123";
        var privatePlaytest = policy(destination, true);
        assertEquals(destination, privatePlaytest.dsn());
        assertTrue(privatePlaytest.errorsEnabled());
        assertTrue(privatePlaytest.performanceEnabled());
        assertEquals("", policy("", false).dsn());
        for (String invalid : List.of(
                "", "http://key@example.invalid/1", "https://example.invalid/1", "https://key:secret@example.invalid/1",
                "https://key@example.invalid/project", "https://k%65y@example.invalid/1", "https://key@example.invalid/%31",
                "https://key@example.invalid/pre%66ix/1", "https://key@example.invalid:/1", "https://key@example.invalid:0/1",
                "https://key@example.invalid:65536/1", "https://key@example.invalid:-1/1",
                "https://key@example.invalid:2147483648/1", "https://key@example.invalid/1?secret=value",
                "https://key@example.invalid/1#fragment", "https://key@example.invalid/", "file:///private/report", "not a URI")) {
            assertThrows(IllegalArgumentException.class, () -> policy(invalid, true));
        }
    }

    private static TelemetryPolicy policy(String dsn, boolean privatePlaytest) {
        return new TelemetryPolicy(dsn, "veiled@test+development", "development", privatePlaytest, TelemetryLimits.defaults());
    }
}
