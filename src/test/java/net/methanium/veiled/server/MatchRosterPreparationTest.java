package net.methanium.veiled.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.server.match.MatchRosterPreparation;
import net.methanium.veiled.server.setup.PublicRosterPreparation;
import java.util.concurrent.TimeUnit;
import net.methanium.veiled.config.model.GameConfigs;
import net.methanium.veiled.game.content.ContentCatalog;
import net.methanium.veiled.game.content.core.CoreContent;
import net.methanium.veiled.game.content.role.roster.model.RosterConfiguration;
import net.methanium.veiled.game.content.role.roster.model.RosterCounts;
import net.methanium.veiled.game.session.state.MatchParameters;
import org.junit.jupiter.api.Test;

class MatchRosterPreparationTest {
    @Test
    void preparedPublicReferenceIsIndependentOfTheStartingAssignments() throws Exception {
        CoreContent.initialize();
        var content = ContentCatalog.fromRegistries();
        var configuration = new RosterConfiguration(new RosterCounts(3, 0, 0, 1),
            Set.of("imp", "snake_charmer", "chef", "monk", "empath", "soldier", "washerwoman"));
        var players = List.of(new UUID(0, 1), new UUID(0, 2), new UUID(0, 3), new UUID(0, 4));
        var parameters = MatchParameters.snapshot(GameConfigs.standard(), configuration);
        var firstPins = Map.of(players.getFirst(), "imp");
        try (var publicAnalysis = new PublicRosterPreparation();
                var book = publicAnalysis.retain(new PublicRosterPreparation.Key(content, configuration,
                    parameters.roleRules(), players, 1, firstPins))) {
            var ready = book.completion().get(20, TimeUnit.SECONDS);
            try (var one = new MatchRosterPreparation(content, configuration, parameters, players, firstPins, 1).submit(ready);
                    var two = new MatchRosterPreparation(content, configuration, parameters, players,
                        Map.of(players.getLast(), "imp"), 2).submit()) {
                var first = one.completion().get(20, TimeUnit.SECONDS);
                var second = two.completion().get(20, TimeUnit.SECONDS);
                one.workerFinished().get(5, TimeUnit.SECONDS);
                two.workerFinished().get(5, TimeUnit.SECONDS);
                assertEquals("imp", first.roster().assignments().get(players.getFirst()).id());
                assertEquals("imp", second.roster().assignments().get(players.getLast()).id());
                assertFalse(first.roster().containsRole("lunatic"));
                assertFalse(second.roster().containsRole("lunatic"));
                assertTrue(first.publicRoster().domain().membership().contains("lunatic"));
                assertEquals(first.publicRoster().domain().orderedIds(), second.publicRoster().domain().orderedIds());
                assertEquals(first.publicRoster().analysis(), second.publicRoster().analysis());
                assertSame(ready.roster(), first.publicRoster());
                assertEquals(first.publicSynergy(), second.publicSynergy());
            }
        }
    }
}
