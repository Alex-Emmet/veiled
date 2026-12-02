package net.methanium.veiled.game.content.role.roster.calibration;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.stream.Stream;
import net.methanium.veiled.game.content.role.roster.model.RosterCounts;

// Each operation owns its store. Groups and realizations are read in first-seen order.
public interface ExactRosterStore extends AutoCloseable {
    record Realization(List<String> roles, RosterCounts counts) {}

    interface Group {
        double weight();
        int realizationCount();
        Realization realization(int ordinal);
    }

    void append(String canonicalKey, String realizationKey, double weight, Realization realization);
    Stream<? extends Group> groups();
    @Override void close();

    static ExactRosterStore resident() {
        return new ExactRosterStore() {
            private final LinkedHashMap<String, ResidentGroup> groups = new LinkedHashMap<>();

            @Override
            public void append(String canonicalKey, String realizationKey, double weight, Realization realization) {
                groups.computeIfAbsent(canonicalKey, ignored -> new ResidentGroup(weight))
                    .variants.putIfAbsent(realizationKey, realization);
            }

            @Override
            public Stream<? extends Group> groups() {
                return groups.values().stream();
            }

            @Override
            public void close() {
                groups.clear();
            }
        };
    }

    final class ResidentGroup implements Group {
        private final double weight;
        private final LinkedHashMap<String, Realization> variants = new LinkedHashMap<>();

        private ResidentGroup(double weight) {
            this.weight = weight;
        }

        @Override public double weight() { return weight; }
        @Override public int realizationCount() { return variants.size(); }
        @Override public Realization realization(int ordinal) {
            return variants.values().stream().skip(ordinal).findFirst().orElseThrow();
        }
    }
}
