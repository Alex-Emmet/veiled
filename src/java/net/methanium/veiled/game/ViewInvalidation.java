package net.methanium.veiled.game;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

/** Coalesces publications until the outer authoritative mutation finishes. */
public final class ViewInvalidation implements MatchViews {
    private final MatchViews publisher;
    private final Set<UUID> recipients = new LinkedHashSet<>();
    private boolean publicChange;
    private int depth;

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
        boolean all = publicChange;
        var affected = Set.copyOf(recipients);
        publicChange = false;
        recipients.clear();
        if (all) publisher.publishAll();
        else publisher.publishAffected(affected);
    }

    @Override
    public void sessionEnded(UUID playerId) { publisher.sessionEnded(playerId); }

    @Override
    public void resynchronize(UUID playerId) { publisher.resynchronize(playerId); }

    @Override
    public String diagnostics() { return publisher.diagnostics(); }

    @Override public void refreshActionBindings(Set<UUID> players) { publisher.refreshActionBindings(players); }
}
