package net.methanium.veiled.client.screen.cartography.editor;

import net.methanium.veiled.client.screen.widgets.UiRect;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class MapEditorFieldsTest {
    @Test void onlyMatchingServerValuesAcknowledgePendingFields() {
        var fields = new MapEditorFields();
        fields.edit("name", "Local", "Original");
        fields.edit("area", "20", "16");
        assertFalse(fields.canPublish());
        assertEquals(java.util.List.of("area", "name"), fields.pendingFieldKeys());
        assertEquals(2, fields.pendingCount());
        assertThrows(UnsupportedOperationException.class, () -> fields.pendingKeys().clear());
        fields.reconcile("name", "Remote");
        assertTrue(fields.conflicted("name"));
        fields.reconcile("area", "20");
        assertEquals(1, fields.pendingCount());
        fields.keepLocalAndRebase("name");
        assertFalse(fields.conflicted("name"));
        assertFalse(fields.canPublish());
        fields.reconcile("name", "Remote");
        assertFalse(fields.canPublish(), "An unrelated save acknowledgement must not discard the draft");
        fields.reconcile("name", "Local");
        assertTrue(fields.canPublish());
    }

    @Test void missingMarkersHaveNoHitTargetAndDoNotExpandTheProjection() {
        var missing = new MapEditorScreen.Choice(net.methanium.veiled.map.authoring.target.EditorTarget.daySpawn(),
            net.minecraft.network.chat.Component.literal("Missing"), null);
        var bounds = new UiRect(0, 0, 200, 200);
        var projection = MapOverviewProjection.fit(new net.methanium.veiled.network.view.cartography.MapEditorAreaView(100, 200, 20),
            java.util.List.of(missing), bounds);
        assertEquals(100, projection.centerX());
        assertEquals(200, projection.centerZ());
        assertNull(MapOverviewRenderer.targetAt(java.util.List.of(missing), projection, 100, 100));
    }

    @Test void conflictsDependOnValuesRatherThanViewRevision() {
        assertFalse(new MapEditorFields.FieldDraft("local", "baseline", "baseline").conflicted());
        assertTrue(new MapEditorFields.FieldDraft("local", "baseline", "remote").conflicted());
        assertFalse(new MapEditorFields.FieldDraft("remote", "baseline", "remote").conflicted());
        assertFalse(new MapEditorFields.FieldDraft("local", "remote", "remote").conflicted());
    }

    @Test void tabLayoutReservesFixedHeaderAndFooterAtSupportedSizes() {
        for (int[] size : new int[][] { {320, 240}, {426, 240}, {640, 360}, {854, 480} }) {
            var layout = MapEditorLayout.calculate(size[0], size[1]);
            assertTrue(layout.header().bottom() <= layout.tabs().top());
            assertTrue(layout.tabs().bottom() <= layout.content().top());
            assertTrue(layout.content().bottom() <= layout.footer().top());
            assertTrue(layout.content().height() > 20);
            assertTrue(layout.footer().bottom() <= size[1]);
        }
    }
}
