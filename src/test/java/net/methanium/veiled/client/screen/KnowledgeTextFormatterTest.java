package net.methanium.veiled.client.screen;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.MatchPhase;

final class KnowledgeTextFormatterTest {
    @Test
    void phasesMapToKnowledgeTimingKinds() {
        assertEquals(KnowledgeTextFormatter.TimingKind.STARTING, KnowledgeTextFormatter.timingKind(MatchPhase.STARTING));
        assertEquals(KnowledgeTextFormatter.TimingKind.MORNING, KnowledgeTextFormatter.timingKind(MatchPhase.MORNING));
        assertEquals(KnowledgeTextFormatter.TimingKind.DAY, KnowledgeTextFormatter.timingKind(MatchPhase.FREE_DAY));
        assertEquals(KnowledgeTextFormatter.TimingKind.MEETING, KnowledgeTextFormatter.timingKind(MatchPhase.MEETING));
        assertEquals(KnowledgeTextFormatter.TimingKind.RETURN_HOME, KnowledgeTextFormatter.timingKind(MatchPhase.RETURN_HOME));
        assertEquals(KnowledgeTextFormatter.TimingKind.NIGHT, KnowledgeTextFormatter.timingKind(MatchPhase.NIGHT_SELECTION));
        assertEquals(KnowledgeTextFormatter.TimingKind.NIGHT, KnowledgeTextFormatter.timingKind(MatchPhase.NIGHT_RESOLUTION));
        assertEquals(KnowledgeTextFormatter.TimingKind.GAME_END, KnowledgeTextFormatter.timingKind(MatchPhase.GAME_END));
    }
}
