package net.methanium.veiled.network;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.map.validation.IssueSeverity;
import net.methanium.veiled.network.view.cartography.MapEditorIssueIndex;
import net.methanium.veiled.network.view.cartography.MapEditorIssueView;
import net.methanium.veiled.network.view.cartography.MapEditorView;
import org.junit.jupiter.api.Test;

class MapEditorIssueIndexTest {
    @Test void reportPagesRetainGlobalCountsAmbiguityAndFilteredOrder() {
        var issues = new ArrayList<MapEditorIssueView>();
        for (int index = 0; index < 300; index++) {
            issues.add(new MapEditorIssueView(index % 2 == 0 ? IssueSeverity.ERROR : IssueSeverity.WARNING,
                "code", "field[" + index + "]", List.of(Integer.toString(index)), "geometry", null));
        }
        issues.add(issues.getFirst());
        var view = new MapEditorView(UUID.randomUUID(), 1, "map", "level", null, null, List.of(), List.of(), issues);
        UUID report = UUID.randomUUID();
        var index = new MapEditorIssueIndex(view, report);
        var first = index.page(0, "", "", "", List.of());
        var last = index.page(256, "", "", "", List.of());
        assertEquals(256, first.issues().size());
        assertEquals(45, last.issues().size());
        assertEquals(151, last.evidence().errors());
        assertEquals(150, last.evidence().warnings());
        assertTrue(first.evidence().ambiguous().contains(0));
        assertTrue(last.evidence().ambiguous().contains(44));
        assertEquals(report, last.evidence().reportId());
        var filtered = index.page(0, "", "ERROR", "geometry", List.of());
        assertEquals(151, filtered.issues().size());
        assertEquals(issues.get(2), filtered.issues().get(1));
        assertEquals(filtered, index.page(0, "", "ERROR", "geometry", List.of()));
        assertThrows(IllegalArgumentException.class, () -> index.page(-1, "", "", "", List.of()));
    }
}
