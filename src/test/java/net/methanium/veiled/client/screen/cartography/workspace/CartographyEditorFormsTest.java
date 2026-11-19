package net.methanium.veiled.client.screen.cartography.workspace;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.client.editor.*;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;

class CartographyEditorFormsTest {
    @Test
    void pageRenameAndDimensionsRemainIndependent() {
        var forms = new CartographyEditorForms();
        var renameKey = new CartographyEditorForms.FormKey("village", "PAGE_RENAME", null);
        var dimensionsKey = new CartographyEditorForms.FormKey("village", "PAGE_DIMENSIONS", null);
        var rename = forms.open(renameKey, "Village", 1);
        rename.registerField("name", "Village");
        var dimensions = forms.open(dimensionsKey, "512x512", 1);
        dimensions.registerField("width", "512");
        dimensions.setValue("width", "1024");

        forms.discard(renameKey);

        assertEquals("1024", forms.draft(dimensionsKey).value("width"));
        assertTrue(forms.dirty(dimensionsKey));
    }

    @Test
    void pendingDraftCannotChangeAndRejectionPreservesItsValues() {
        var forms = new CartographyEditorForms();
        var key = new CartographyEditorForms.FormKey("village", "LABEL", "label-1");
        var draft = forms.open(key, "label", 1);
        draft.registerField("text", "Label");
        draft.setValue("text", "Edited");
        var ticket = new net.methanium.veiled.client.editor.CartographyEditClient.SubmissionTicket(
            java.util.UUID.randomUUID(), java.util.UUID.randomUUID(), 1);
        forms.beginSubmission(key, ticket);

        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
            () -> draft.setValue("text", "Changed"));
        forms.reject(key);

        assertEquals("Edited", forms.draft(key).value("text"));
        assertFalse(forms.draft(key).pending());
    }

    @Test
    void remoteChangePreservesDirtyFormAndMarksConflict() {
        var forms = new CartographyEditorForms();
        var key = new CartographyEditorForms.FormKey("village", "PROJECTION", null);

        var draft = forms.open(key, "projection-v1", 10);
        draft.registerField("scale", "1.0");
        draft.setValue("scale", "2.0");
        forms.observeServer(key, "projection-v2", 11);

        assertEquals("2.0", forms.draft(key).value("scale"));
        assertTrue(forms.draft(key).conflicted());
    }

    @Test
    void cleanRemoteChangeReloadsFieldsAndDifferentObjectsHaveSeparateDrafts() {
        var forms = new CartographyEditorForms();
        var first = new CartographyEditorForms.FormKey("village", "LABEL", "label-1");
        var second = new CartographyEditorForms.FormKey("village", "LABEL", "label-2");

        forms.open(first, "first-v1", 1).registerField("text", "First");
        forms.open(second, "second-v1", 1).registerField("text", "Second");
        forms.draft(second).setValue("text", "Edited second");

        forms.open(first, "first-v2", 2);
        assertEquals(Map.of(), forms.draft(first).values());
        assertFalse(forms.draft(first).conflicted());
        forms.open(second, "second-v1", 2);
        assertEquals("Edited second", forms.draft(second).value("text"));
        assertTrue(forms.anyDirty());
    }

    @Test
    void keepLocalAdvancesBaselineAndReloadDiscardsEdits() {
        var forms = new CartographyEditorForms();
        var key = new CartographyEditorForms.FormKey("village", "PROJECTION", null);
        forms.open(key, "projection-v1", 10).registerField("scale", "1.0");
        forms.draft(key).setValue("scale", "2.0");
        forms.observeServer(key, "projection-v2", 11);

        forms.keepLocal(key, "projection-v2", 11);
        assertEquals("2.0", forms.draft(key).value("scale"));
        assertFalse(forms.draft(key).conflicted());

        forms.reload(key, "projection-v2", 11);
        assertEquals(Map.of(), forms.draft(key).values());
        assertFalse(forms.draft(key).dirty());
    }
}
