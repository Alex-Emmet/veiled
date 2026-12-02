package net.methanium.veiled.hosting;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class HostingConfigurationTest {
    @TempDir
    Path directory;

    @Test
    void legacyConfigurationKeepsPendingBudgetAndIntegratedPopulation() throws IOException {
        var file = directory.resolve("hosting.properties");
        Files.writeString(file, "relayHost=localhost\n");

        var limits = HostingConfiguration.load(file).admissions();
        assertEquals(32, limits.pendingAuthentications());
        assertEquals(7, limits.activeExternalConnections());
        assertEquals(8, limits.playerSlots());
    }

    @Test
    void loadsIndependentLimitsAndIncludesOneHostSlot() throws IOException {
        var file = directory.resolve("hosting.properties");
        Files.writeString(file, "pendingAuthentications=2\nactiveExternalConnections=4000\n");

        var limits = HostingConfiguration.load(file).admissions();
        assertEquals(2, limits.pendingAuthentications());
        assertEquals(4000, limits.activeExternalConnections());
        assertEquals(4001, limits.playerSlots());
    }

    @Test
    void rejectsInvalidLimitsAndHostSlotOverflow() {
        assertThrows(IllegalArgumentException.class, () -> new HostingConfiguration.AdmissionLimits(0, 1));
        assertThrows(IllegalArgumentException.class, () -> new HostingConfiguration.AdmissionLimits(1, 0));
        assertThrows(IllegalArgumentException.class,
            () -> new HostingConfiguration.AdmissionLimits(1, Integer.MAX_VALUE));
    }
}
