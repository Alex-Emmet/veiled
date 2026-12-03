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
    private boolean retired;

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
        if (retired) return;
        recipients.add(playerId);
        if (depth == 0) flush();
    }

    @Override
    public void publishAll() {
        if (retired) return;
        publicChange = true;
        if (depth == 0) flush();
    }

    private void flush() {
        if (retired || depth != 0 || publishing) return;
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

    public void retireTerminal() {
        if (retired) return;
        if (depth != 0 || publishing) throw new IllegalStateException("Cannot retire an active view mutation");
        retired = true;
        publicChange = false;
        recipients.clear();
        pendingActionBindings.clear();
    }

    @Override
    public void sessionEnded(UUID playerId) { publisher.sessionEnded(playerId); }

    @Override
    public void resynchronize(UUID playerId) {
        if (retired) return;
        retryPendingPublications();
        publisher.resynchronize(playerId);
    }

    @Override
    public String diagnostics() { return publisher.diagnostics(); }

    @Override public void refreshActionBindings(Set<UUID> players) {
        if (retired) return;
        pendingActionBindings.addAll(players);
        if (depth == 0) flush();
    }
}
