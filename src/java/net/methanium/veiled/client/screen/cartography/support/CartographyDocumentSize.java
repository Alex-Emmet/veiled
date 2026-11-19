package net.methanium.veiled.client.screen.cartography.support;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.map.cartography.validation.*;

import net.methanium.veiled.client.editor.*;

import java.util.UUID;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Consumer;
import net.methanium.veiled.client.editor.ClientMapEditorState;
import net.methanium.veiled.map.cartography.validation.CartographySizeBudget;
import net.methanium.veiled.network.view.cartography.MapEditorView;
import net.minecraft.network.chat.Component;

public final class CartographyDocumentSize {
    private static final String TASK = "document_size";
    private final CartographyEditorJobs jobs;
    private final Consumer<String> error;
    private final Runnable rebuild;
    private final CartographySizeBudget sizeBudget = new CartographySizeBudget();
    private UUID session;
    private long revision = -1, pendingRevision = -1, bytes = -1;
    private boolean pending, failed;

    public CartographyDocumentSize(CartographyEditorJobs jobs, Consumer<String> error, Runnable rebuild) {
        this.jobs = jobs;
        this.error = error;
        this.rebuild = rebuild;
    }

    public boolean sessionChanged(UUID current) {
        boolean changed = session != null && !session.equals(current);
        session = current;
        return changed;
    }

    public void tick(MapEditorView view) {
        if (!ClientMapEditorState.cartographyReady() || revision == view.cartography().revision()
                || pendingRevision == view.cartography().revision()) return;
        if (pending) jobs.cancel(TASK);
        long capturedRevision = view.cartography().revision();
        var snapshot = ClientMapEditorState.cartography();
        UUID capturedSession = view.sessionId();
        pending = true;
        pendingRevision = capturedRevision;
        jobs.submit(TASK, () -> sizeBudget.encodedSize(snapshot), (result, failure) -> {
            if (pendingRevision == capturedRevision) {
                pending = false;
                pendingRevision = -1;
            }
            var current = ClientMapEditorState.view();
            if (current != null && current.sessionId().equals(capturedSession) && current.cartography().revision() == capturedRevision) {
                revision = capturedRevision;
                bytes = failure == null ? result : -1;
                failed = failure != null;
                if (failure instanceof RejectedExecutionException)
                    error.accept(Component.translatable("screen.veiled.cartography.worker_busy").getString());
                if (failure != null) rebuild.run();
            }
        });
    }

    public long bytes() { return bytes; }
    public boolean failed() { return failed; }
    public void retry() { failed = false; revision = -1; }
    public void cancel() { jobs.cancel(TASK); pending = false; pendingRevision = -1; }
    public void reset() { cancel(); revision = -1; }
    public void dispose() { cancel(); }
}
