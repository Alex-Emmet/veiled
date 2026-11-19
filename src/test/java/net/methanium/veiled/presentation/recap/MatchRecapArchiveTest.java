package net.methanium.veiled.presentation.recap;

import java.util.*;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.presentation.recap.model.*;
import net.methanium.veiled.server.recap.MatchRecapArchive;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MatchRecapArchiveTest {
    private MatchRecap recap(UUID id, UUID participant) {
        return new MatchRecap(id, 1, new RecapBounds(0, 0), Team.GOOD, false,
            List.of(new RecapPlayer(participant, "Alice", 0, "chef", "chef", Team.GOOD, true, PersonalResult.WIN)),
            new VictoryStory(RecapMessage.of("result.veiled.ending.standard_good_no_instigator.title"), List.of(),
                List.of("standard_good_no_instigator")), List.of());
    }
    @Test void audienceIsCapturedAndNewVisitorsCannotReadOrReplacePointers() {
        var epoch = UUID.randomUUID(); var player = UUID.randomUUID(); var observer = UUID.randomUUID(); var stranger = UUID.randomUUID();
        try (var archive = new MatchRecapArchive()) {
            var key = new RecapKey(epoch, UUID.randomUUID());
            var audience = new HashSet<>(Set.of(player, observer));
            var entry = archive.capture(key, recap(key.matchId(), player), audience);
            audience.clear();
            assertSame(entry, archive.find(key, player)); assertSame(entry, archive.find(key, observer));
            assertNull(archive.find(key, stranger)); assertNull(archive.latest(stranger));
            assertEquals(PersonalResult.WIN, entry.result(player)); assertEquals(PersonalResult.OBSERVER, entry.result(observer));
            var privateKey = new RecapKey(epoch, UUID.randomUUID());
            archive.capture(privateKey, recap(privateKey.matchId(), stranger), Set.of(stranger));
            assertSame(entry, archive.latest(player));
            var next = new RecapKey(epoch, UUID.randomUUID());
            var newer = archive.capture(next, recap(next.matchId(), player), Set.of(player));
            assertSame(newer, archive.latest(player));
            assertSame(entry, archive.capture(key, recap(key.matchId(), player), Set.of(stranger)));
            assertSame(newer, archive.latest(player)); assertNull(archive.find(key, stranger));
        }
    }
    @Test void retentionIsBoundedAndUsesCompletionOrderNotUuidOrder() {
        UUID epoch = UUID.randomUUID(), viewer = UUID.randomUUID();
        try (var archive = new MatchRecapArchive()) {
            var oldest = new RecapKey(epoch, new UUID(-1, -1));
            archive.capture(oldest, recap(oldest.matchId(), viewer), Set.of(viewer));
            for (int i = 0; i < 8; i++) {
                var key = new RecapKey(epoch, new UUID(0, i));
                archive.capture(key, recap(key.matchId(), viewer), Set.of(viewer));
            }
            assertEquals(8, archive.entries().size()); assertNull(archive.find(oldest, viewer));
            assertEquals(new UUID(0, 7), archive.latest(viewer).key().matchId());
        }
    }
}
