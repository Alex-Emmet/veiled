package net.methanium.veiled.client.screen;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.game.information.InformationPresentations;
import net.methanium.veiled.game.information.InformationSubject;
import net.methanium.veiled.game.information.InformationValue;
import net.methanium.veiled.game.information.ObservationType;
import net.methanium.veiled.network.view.KnowledgeView;

class LetterKnowledgeRoutingTest {
    private static KnowledgeView knowledge(String source, MatchPhase phase) {
        return new KnowledgeView(ObservationType.CUSTOM, InformationSubject.none(), InformationValue.integer(0), source, 0, phase);
    }

    @Test
    void specializedSourcesOverrideEveryDeliveryPhase() {
        var expected = Map.of(
            "instigator_safe_claims", LetterKnowledgeRouting.Group.SAFE_CLAIMS,
            "snitch_safe_claims", LetterKnowledgeRouting.Group.SAFE_CLAIMS,
            "snitch_identity", LetterKnowledgeRouting.Group.TEAM,
            "godfather_info", LetterKnowledgeRouting.Group.TEAM,
            "prosecutor_target", LetterKnowledgeRouting.Group.PROSECUTOR);
        for (var entry : expected.entrySet()) {
            for (var phase : MatchPhase.values()) {
                assertEquals(entry.getValue(), LetterKnowledgeRouting.classify(knowledge(entry.getKey(), phase)));
            }
        }
    }

    @Test
    void ordinaryAndUnknownInformationUseDeliveryPhase() {
        assertEquals(LetterKnowledgeRouting.Group.INITIAL, LetterKnowledgeRouting.classify(knowledge("chef_info", MatchPhase.STARTING)));
        assertEquals(LetterKnowledgeRouting.Group.DAILY, LetterKnowledgeRouting.classify(knowledge("undertaker_info", MatchPhase.NIGHT_RESOLUTION)));
        assertEquals(LetterKnowledgeRouting.Group.INITIAL, LetterKnowledgeRouting.classify(knowledge("future_source", MatchPhase.STARTING)));
        assertEquals(LetterKnowledgeRouting.Group.DAILY, LetterKnowledgeRouting.classify(knowledge("future_source", MatchPhase.MEETING)));
    }

    @Test
    void partitionPreservesEntriesExactlyOnceAndKeepsOrderWithinEachImmutableGroup() {
        var entries = List.of(knowledge("chef_info", MatchPhase.STARTING), knowledge("instigator_safe_claims", MatchPhase.STARTING),
            knowledge("prosecutor_target", MatchPhase.STARTING), knowledge("empath_info", MatchPhase.NIGHT_RESOLUTION),
            knowledge("clockmaker_info", MatchPhase.STARTING));
        var grouped = LetterKnowledgeRouting.partition(entries);
        var flattened = grouped.values().stream().flatMap(List::stream).toList();
        assertEquals(entries.size(), flattened.size());
        for (var entry : entries) assertEquals(1, flattened.stream().filter(candidate -> candidate == entry).count());
        assertEquals(List.of(entries.getFirst(), entries.getLast()), grouped.get(LetterKnowledgeRouting.Group.INITIAL));
        assertThrows(UnsupportedOperationException.class, () -> grouped.clear());
        assertThrows(UnsupportedOperationException.class, () -> grouped.get(LetterKnowledgeRouting.Group.INITIAL).clear());
    }

    @Test
    void everyRegisteredSourceHasADestination() {
        for (String source : InformationPresentations.all().keySet()) {
            assertNotNull(LetterKnowledgeRouting.classify(knowledge(source, MatchPhase.STARTING)), source);
        }
    }
}
