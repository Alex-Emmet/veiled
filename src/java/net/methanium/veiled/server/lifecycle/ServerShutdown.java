package net.methanium.veiled.server.lifecycle;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.function.Supplier;

public final class ServerShutdown {
    public record Report(List<DrainOutcome> outcomes) {
        public Report { outcomes = List.copyOf(outcomes); }

        public boolean isSettled() {
            return outcomes.stream().allMatch(DrainOutcome::isSettled);
        }
    }

    private final LinkedHashMap<String, DrainOutcome> outcomes = new LinkedHashMap<>();

    public DrainOutcome run(String resource, Runnable action) {
        return drain(resource, () -> {
            action.run();
            return DrainOutcome.settled(resource);
        });
    }

    public DrainOutcome drain(String resource, Supplier<DrainOutcome> action, DrainOutcome... prerequisites) {
        var previous = outcomes.get(resource);
        if (previous != null && previous.isSettled()) return previous;
        DrainOutcome result = null;
        for (var prerequisite : prerequisites) {
            if (!prerequisite.isSettled()) {
                result = DrainOutcome.retained(resource, "Waiting for " + prerequisite.resource());
                break;
            }
        }
        if (result == null) {
            try { result = action.get(); }
            catch (RuntimeException failure) { result = DrainOutcome.failed(resource, failure); }
        }
        outcomes.put(resource, result);
        return result;
    }

    public Report report() {
        return new Report(List.copyOf(outcomes.values()));
    }
}
