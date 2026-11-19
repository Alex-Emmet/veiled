package net.methanium.veiled.game.mechanics.action.night;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.methanium.veiled.game.session.state.MatchPhase;

public final class NightResponseService {
    private final Supplier<MatchPhase> phase;
    private final Consumer<UUID> publish;
    private final Map<UUID, Long> revisions = new HashMap<>();

    public NightResponseService(Supplier<MatchPhase> phase, Consumer<UUID> publish) {
        this.phase = java.util.Objects.requireNonNull(phase);
        this.publish = java.util.Objects.requireNonNull(publish);
    }
    public long revision(UUID viewer) { return revisions.getOrDefault(viewer, 1L); }
    public void contentChanged(UUID viewer) {
        if (phase.get() != MatchPhase.NIGHT_SELECTION) return;
        revisions.put(viewer, Math.incrementExact(revision(viewer)));
        publish.accept(viewer);
    }
    public void clear() { revisions.clear(); }
}
