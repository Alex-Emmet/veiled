package net.methanium.veiled.client.screen.cartography.workspace;

import net.methanium.veiled.client.screen.*;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import net.methanium.veiled.client.editor.CartographyEditClient.SubmissionStatus;
import net.methanium.veiled.client.editor.CartographyEditClient.SubmissionTicket;
import org.junit.jupiter.api.Test;

class CartographyFormSubmissionsTest {
    @Test
    void acceptanceClearsOnlyTheSubmittedFormAndRunsCallback() {
        var status = new AtomicReference<>(SubmissionStatus.PENDING);
        var submissions = new CartographyFormSubmissions(ignored -> status.get());
        var forms = new CartographyEditorForms();
        var submittedKey = new CartographyEditorForms.FormKey("village", "PAGE_RENAME", null);
        var otherKey = new CartographyEditorForms.FormKey("village", "PAGE_WINDOW", null);
        forms.open(submittedKey, "Village", 1).registerField("name", "Village");
        forms.open(otherKey, "window", 1).registerField("left", "0");
        forms.draft(submittedKey).setValue("name", "New name");
        forms.draft(otherKey).setValue("left", "4");
        var ticket = new SubmissionTicket(UUID.randomUUID(), UUID.randomUUID(), 1);
        forms.beginSubmission(submittedKey, ticket);
        var accepted = new java.util.concurrent.atomic.AtomicBoolean();
        assertTrue(submissions.begin(ticket, submittedKey, () -> accepted.set(true)));
        assertFalse(submissions.tick(forms));

        status.set(SubmissionStatus.ACCEPTED);
        assertTrue(submissions.tick(forms));
        assertTrue(accepted.get());
        assertEquals("4", forms.draft(otherKey).value("left"));
        assertFalse(submissions.pending());
    }

    @Test
    void rejectionUnlocksAndRetainsSubmittedForm() {
        var status = new AtomicReference<>(SubmissionStatus.REJECTED);
        var submissions = new CartographyFormSubmissions(ignored -> status.get());
        var forms = new CartographyEditorForms();
        var key = new CartographyEditorForms.FormKey("village", "LABEL", "label");
        forms.open(key, "baseline", 2).registerField("text", "Original");
        forms.draft(key).setValue("text", "Local edit");
        var ticket = new SubmissionTicket(UUID.randomUUID(), UUID.randomUUID(), 2);
        forms.beginSubmission(key, ticket);
        submissions.begin(ticket, key, () -> {});

        assertTrue(submissions.tick(forms));
        assertEquals("Local edit", forms.draft(key).value("text"));
        assertFalse(forms.draft(key).pending());
    }
}
