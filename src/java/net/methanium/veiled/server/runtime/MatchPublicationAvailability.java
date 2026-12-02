package net.methanium.veiled.server.runtime;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.function.Function;
import net.methanium.veiled.infrastructure.world.WorldState;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor.Submission;

final class MatchPublicationAvailability {
    private static final long REFRESH_TICKS = 600;

    private static final class Entry {
        final String map;
        final UUID publication;
        final Callable<WorldState> verify;
        WorldState state = WorldState.PENDING;
        long refreshAt = Long.MIN_VALUE;

        Entry(String map, UUID publication, Callable<WorldState> verify) {
            this.map = map;
            this.publication = publication;
            this.verify = verify;
        }
    }

    private record Probe(Entry entry, Submission<WorldState> work) {}

    private final Map<String, Entry> entries = new LinkedHashMap<>();
    private final Function<String, UUID> currentPublication;
    private final Function<Callable<WorldState>, Submission<WorldState>> submit;
    private Probe pending;

    MatchPublicationAvailability(Function<String, UUID> currentPublication,
            Function<Callable<WorldState>, Submission<WorldState>> submit) {
        this.currentPublication = currentPublication;
        this.submit = submit;
    }

    WorldState state(String map, UUID publication, Callable<WorldState> verify) {
        var current = entries.get(map);
        if (current != null && current.publication.equals(publication)) return current.state;
        entries.put(map, new Entry(map, publication, verify));
        return WorldState.PENDING;
    }

    boolean advance(long tick, String selectedMap) {
        boolean changed = settle(tick);
        if (pending != null) return changed;

        entries.values().removeIf(entry -> !entry.publication.equals(currentPublication.apply(entry.map)));
        var preferred = entries.get(selectedMap);
        var next = preferred != null && preferred.refreshAt <= tick ? preferred
            : entries.values().stream().filter(entry -> entry.refreshAt <= tick).findFirst().orElse(null);
        if (next != null) {
            var work = submit.apply(next.verify);
            if (work.admitted()) pending = new Probe(next, work);
        }
        return changed;
    }

    private boolean settle(long tick) {
        if (pending == null || !pending.work().workerFinished().isDone()) return false;
        var probe = pending;
        pending = null;
        var entry = probe.entry();
        if (entries.get(entry.map) != entry || !entry.publication.equals(currentPublication.apply(entry.map))) return false;

        var result = probe.work().completion();
        var state = result.isCompletedExceptionally() ? WorldState.UNAVAILABLE : result.getNow(WorldState.UNAVAILABLE);
        boolean changed = entry.state != state;
        entry.state = state;
        entry.refreshAt = tick + REFRESH_TICKS;
        entries.remove(entry.map);
        entries.put(entry.map, entry);
        return changed;
    }
}
