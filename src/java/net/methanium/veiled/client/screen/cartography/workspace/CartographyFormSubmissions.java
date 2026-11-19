package net.methanium.veiled.client.screen.cartography.workspace;

import net.methanium.veiled.client.screen.*;

import java.util.Objects;
import java.util.function.Function;
import net.methanium.veiled.client.editor.CartographyEditClient.SubmissionStatus;
import net.methanium.veiled.client.editor.CartographyEditClient.SubmissionTicket;

final class CartographyFormSubmissions {
    record PendingApply(SubmissionTicket ticket, CartographyEditorForms.FormKey key, Runnable onAccepted) {}

    private final Function<SubmissionTicket, SubmissionStatus> status;
    private PendingApply pending;
    private boolean rejected;

    CartographyFormSubmissions(Function<SubmissionTicket, SubmissionStatus> status) {
        this.status = Objects.requireNonNull(status);
    }

    boolean pending() { return pending != null; }

    boolean begin(SubmissionTicket ticket, CartographyEditorForms.FormKey key, Runnable onAccepted) {
        if (pending != null || ticket == null) return false;
        pending = new PendingApply(ticket, key, onAccepted == null ? () -> {} : onAccepted);
        return true;
    }

    boolean tick(CartographyEditorForms forms) {
        if (pending == null) return false;
        SubmissionStatus result = status.apply(pending.ticket());
        if (result == null || result == SubmissionStatus.PENDING) return false;

        PendingApply finished = pending;
        pending = null;
        if (result == SubmissionStatus.ACCEPTED) {
            forms.accept(finished.key());
            finished.onAccepted().run();
        } else {
            forms.reject(finished.key());
            rejected = true;
        }
        return true;
    }

    boolean takeRejected() {
        boolean result = rejected;
        rejected = false;
        return result;
    }
}
