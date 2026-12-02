package net.methanium.veiled.server.connection;

import net.methanium.veiled.server.*;

import java.util.ArrayDeque;
import java.util.Collection;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import net.methanium.veiled.debug.performance.*;

public final class ParticipantInitializationQueue {
    private final ArrayDeque<UUID> remaining;
    private final Set<UUID> initialized = new HashSet<>();
    private final Consumer<UUID> initialize;
    public ParticipantInitializationQueue(Collection<UUID> participants, Consumer<UUID> initialize) {
        remaining = new ArrayDeque<>(participants); this.initialize = initialize;
    }
    public void reinitialize(UUID id) {
        initialized.remove(id);
        if (!remaining.contains(id)) remaining.addLast(id);
    }
    public boolean initialized(UUID id) { return initialized.contains(id); }
    public int completed() { return initialized.size(); }
    public boolean step(int maxPlayers, long timeBudgetNanos) {
        long started = System.nanoTime();
        int processed = 0;
        while (!remaining.isEmpty() && processed < maxPlayers && System.nanoTime() - started < timeBudgetNanos) {
            UUID id = remaining.removeFirst();
            try (var ignored = PerformanceTimer.start(PerformanceStage.PARTICIPANT_INITIALIZE)) { initialize.accept(id); }
            initialized.add(id);
            processed++;
        }
        return remaining.isEmpty();
    }
}
