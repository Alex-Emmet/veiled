package net.methanium.veiled.game.knowledge.information.domain;

import java.util.List;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;

@FunctionalInterface
public interface InformationCandidateStore {
    Writer open();

    default UniqueValues openUniqueValues() {
        return residentUniqueValues();
    }

    static UniqueValues residentUniqueValues() {
        var seen = new java.util.HashSet<InformationValue>();
        return new UniqueValues() {
            @Override
            public ExactWork<List<InformationValue>> beginFilter(List<InformationValue> page) {
                var values = new java.util.ArrayList<InformationValue>(page.size());
                return ExactWork.forEach(page, value -> {
                    if (seen.add(value)) values.add(value);
                }).map(ignored -> List.copyOf(values));
            }

            @Override
            public void close() {
                seen.clear();
            }
        };
    }

    interface Writer {
        // Finish each append before starting the next or sealing the store.
        ExactWork<Void> append(List<InformationValue> page);
        Reader seal();
        void cancel();
    }

    interface Reader {
        ExactWork<List<InformationValue>> beginRead(long page);
    }

    interface UniqueValues extends AutoCloseable {
        ExactWork<List<InformationValue>> beginFilter(List<InformationValue> page);
        @Override void close();
    }
}
