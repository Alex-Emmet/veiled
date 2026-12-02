package net.methanium.veiled.game.session.contract;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

/** Coalesces publications until the outer authoritative mutation finishes. */
public final class ViewInvalidation implements MatchViews {
    private final MatchViews publisher;
    private final Set<UUID> recipients = new LinkedHashSet<>();
    private boolean publicChange;
    private int depth;
    private final Set<UUID> pendingActionBindings = new LinkedHashSet<>();
    private boolean publishing;

    public ViewInvalidation(MatchViews publisher) { this.publisher = publisher; }

    @Override
    public void mutate(Runnable mutation) {
        depth++;
        try {
            mutation.run();
        } finally {
            if (--depth == 0) flush();
        }
    }

    @Override
    public void publish(UUID playerId) {
        recipients.add(playerId);
        if (depth == 0) flush();
    }

    @Override
    public void publishAll() {
        publicChange = true;
        if (depth == 0) flush();
    }

    private void flush() {
        if (depth != 0 || publishing) return;
        publishing = true;
        try {
            for (UUID player : Set.copyOf(pendingActionBindings)) {
                try {
                    publisher.refreshActionBindings(Set.of(player));
                    pendingActionBindings.remove(player);
                } catch (RuntimeException failure) {
                    reportPublicationFailure(failure);
                    return;
                }
            }
            boolean all = publicChange;
            var affected = Set.copyOf(recipients);
            if (!all && affected.isEmpty()) return;
            publicChange = false;
            recipients.clear();
            try {
                if (all) publisher.publishAll();
                else publisher.publishAffected(affected);
            } catch (RuntimeException failure) {
                publicChange |= all;
                recipients.addAll(affected);
                reportPublicationFailure(failure);
            }
        } finally { publishing = false; }
    }

    private static void reportPublicationFailure(RuntimeException failure) {
        System.getLogger(ViewInvalidation.class.getName()).log(System.Logger.Level.ERROR,
            "Match publication failed; pending views retained", failure);
    }

    @Override public void retryPendingPublications() { if (depth == 0) flush(); }

    public boolean publicationsPending() {
        return publicChange || !recipients.isEmpty() || !pendingActionBindings.isEmpty();
    }

    @Override
    public void sessionEnded(UUID playerId) { publisher.sessionEnded(playerId); }

    @Override
    public void resynchronize(UUID playerId) {
        retryPendingPublications();
        publisher.resynchronize(playerId);
    }

    @Override
    public String diagnostics() { return publisher.diagnostics(); }

    @Override public void refreshActionBindings(Set<UUID> players) {
        pendingActionBindings.addAll(players);
        if (depth == 0) flush();
    }
}
