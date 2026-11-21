package net.methanium.veiled.map.packageio;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import org.junit.jupiter.api.Test;

class RepairJournalPathsTest {
    private static final String DIGEST = "a".repeat(64);

    @Test void schemaOneSeparatorsMigrateToTheSameCanonicalStaging() throws IOException {
        assertEquals(".install-prepared/payload", RepairJournalPaths.readStaging(1, ".install-prepared/payload"));
        assertEquals(".install-prepared/payload", RepairJournalPaths.readStaging(1, ".install-prepared\\payload"));
    }

    @Test void schemaTwoAcceptsOnlyCanonicalStaging() throws IOException {
        assertEquals(".install-prepared/payload", RepairJournalPaths.readStaging(2, ".install-prepared/payload"));
        assertThrows(IOException.class, () -> RepairJournalPaths.readStaging(2, ".install-prepared\\payload"));
    }

    @Test void unsupportedSchemasAndMissingNamesAreRejected() {
        for (int schema : new int[] {0, 3, -1}) {
            assertThrows(IOException.class, () -> RepairJournalPaths.readStaging(schema, ".install-prepared/payload"));
        }
        assertThrows(IOException.class, () -> RepairJournalPaths.readStaging(1, null));
        assertThrows(IOException.class, () -> RepairJournalPaths.readStaging(2, null));
    }

    @Test void stagingCannotTargetParentsSiblingsOrRoots() {
        for (String name : new String[] {"../.install-prepared/payload", ".install-prepared/../payload",
                ".install-prepared\\..\\payload", ".install-prepared/\\payload", ".install-a/payload/extra",
                "/.install-prepared/payload", "C:\\.install-prepared\\payload", "\\\\host\\share\\payload",
                "C:/.install-prepared/payload", "other/payload", ".install-prepared/other", "payload"}) {
            assertThrows(IOException.class, () -> RepairJournalPaths.readStaging(1, name), name);
            assertThrows(IOException.class, () -> RepairJournalPaths.readStaging(2, name), name);
        }
    }

    @Test void quarantineIsBoundToTheDigestAndACanonicalUuid() throws IOException {
        String uuid = "123e4567-e89b-12d3-a456-426614174000";
        assertEquals(".repair-" + DIGEST + "-" + uuid, RepairJournalPaths.quarantine(".repair-" + DIGEST + "-" + uuid, DIGEST));
        for (String name : new String[] {".repair-" + "b".repeat(64) + "-" + uuid,
                ".repair-" + DIGEST + "-" + uuid.toUpperCase(java.util.Locale.ROOT),
                ".repair-" + DIGEST + "-1-2-3-4-5", ".repair-" + DIGEST + "-not-a-uuid",
                "../.repair-" + DIGEST + "-" + uuid, ".repair-" + DIGEST + "-" + uuid + "/x", DIGEST, null}) {
            assertThrows(IOException.class, () -> RepairJournalPaths.quarantine(name, DIGEST), String.valueOf(name));
        }
        assertThrows(IOException.class, () -> RepairJournalPaths.quarantine(".repair-x-" + uuid, "x"));
    }
}
