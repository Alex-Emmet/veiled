package net.methanium.veiled.server.recap;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.network.recap.RecapArchiveSection;
import net.methanium.veiled.network.recap.RecapProtocol;
import net.methanium.veiled.presentation.recap.model.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class MatchRecapArchiveTest {
    @TempDir Path directory;

    private MatchRecap recap(UUID id, UUID participant, int rosterSize) {
        var players = new ArrayList<RecapPlayer>();
        players.add(new RecapPlayer(participant, "Alice", 0, "chef", "chef", Team.GOOD, true, PersonalResult.WIN));
        for (int seat = 1; seat < rosterSize; seat++) {
            players.add(new RecapPlayer(new UUID(0, seat), "Player " + seat, seat, "chef", "chef", Team.GOOD, true, PersonalResult.WIN));
        }
        return new MatchRecap(id, 1, new RecapBounds(0, 0), Team.GOOD, false, players,
            new VictoryStory(RecapMessage.of("result.veiled.ending.standard_good_no_instigator.title"), List.of(),
                List.of("standard_good_no_instigator")), List.of());
    }

    @Test void audienceAndLegacyBytesRecoverTogether() throws Exception {
        var player = UUID.randomUUID();
        var observer = UUID.randomUUID();
        var stranger = UUID.randomUUID();
        var key = new RecapKey(UUID.randomUUID(), UUID.randomUUID());
        var audience = new HashSet<>(Set.of(player, observer));
        try (var archive = new MatchRecapArchive(directory)) {
            var entry = archive.capture(key, recap(key.matchId(), player, 1), audience);
            audience.clear();
            assertSame(entry, archive.find(key, player));
            assertSame(entry, archive.find(key, observer));
            assertNull(archive.find(key, stranger));
            assertSame(entry, archive.capture(key, recap(key.matchId(), player, 1), Set.of(stranger)));
            advanceUntil(archive, () -> entry.state() == MatchRecapArchive.State.READY);
        }

        try (var recovered = new MatchRecapArchive(directory)) {
            advanceUntil(recovered, () -> recovered.latest(player) != null);
            var entry = recovered.latest(player);
            assertEquals(key, entry.key());
            assertEquals(PersonalResult.WIN, entry.result(player));
            assertEquals(PersonalResult.OBSERVER, entry.result(observer));
            assertNull(recovered.find(key, stranger));
            assertNull(recovered.readPage(entry, stranger, RecapArchiveSection.PLAYERS, 0));
            assertNotNull(entry.legacy());
            var fragment = recovered.readLegacy(entry, observer, 0).completion().get(5, TimeUnit.SECONDS);
            assertEquals(entry.legacy().bytes(), fragment.length);
        }
    }

    @Test void durablePlayerPagesCrossLegacyRosterCapacity() throws Exception {
        var player = UUID.randomUUID();
        var key = new RecapKey(UUID.randomUUID(), UUID.randomUUID());
        int rosterSize = RecapProtocol.MAX_PLAYERS + 1;
        try (var archive = new MatchRecapArchive(directory)) {
            var entry = archive.capture(key, recap(key.matchId(), player, rosterSize), Set.of(player));
            advanceUntil(archive, () -> entry.state() == MatchRecapArchive.State.READY);
            assertNull(entry.legacy());

            var page = archive.readPage(entry, player, RecapArchiveSection.PLAYERS, rosterSize - 1L)
                .completion().get(5, TimeUnit.SECONDS);
            assertEquals(rosterSize - 1L, page.row());
            assertEquals(0, page.part());
            assertTrue(page.lastPart());
            assertTrue(page.bytes().length > 0);
        }
    }

    @Test void byteRetentionRevokesOldAudienceBeforeReclaimingFiles() throws Exception {
        var player = UUID.randomUUID();
        var room = UUID.randomUUID();
        var key = new RecapKey(room, UUID.randomUUID());
        try (var archive = new MatchRecapArchive(directory)) {
            var entry = archive.capture(key, recap(key.matchId(), player, 1), Set.of(player));
            advanceUntil(archive, () -> entry.state() == MatchRecapArchive.State.READY);
        }
        long archiveBytes;
        try (var files = Files.walk(directory)) {
            archiveBytes = files.filter(Files::isRegularFile).mapToLong(file -> file.toFile().length()).sum();
        }

        var next = new RecapKey(room, UUID.randomUUID());
        try (var archive = new MatchRecapArchive(directory, new RecapArchivePolicy(archiveBytes, 0))) {
            advanceUntil(archive, () -> archive.latest(player) != null);
            var old = archive.find(key, player);
            var entry = archive.capture(next, recap(next.matchId(), player, 1), Set.of(player));
            advanceUntil(archive, () -> entry.state() == MatchRecapArchive.State.READY);
            assertNull(archive.find(key, player));
            assertNull(archive.readPage(old, player, RecapArchiveSection.PLAYERS, 0));
            assertEquals(next, archive.latest(player).key());
        }
    }

    @Test void largeRowsContinueAcrossAuthenticatedPages() throws Exception {
        byte[] record = new byte[2 * RecapArchiveSectionFile.PAGE_BYTES + 7];
        var descriptor = RecapArchiveSectionFile.write(directory, "large", writer -> writer.record(out -> out.write(record)));
        assertEquals(1, descriptor.rows());
        assertEquals(3, descriptor.pages());
        RecapArchiveSectionFile.verifyIndex(directory, "large", descriptor);
        var first = RecapArchiveSectionFile.read(directory, "large", descriptor, 0);
        var last = RecapArchiveSectionFile.read(directory, "large", descriptor, 2);
        assertEquals(0, first.row());
        assertFalse(first.lastPart());
        assertEquals(2, last.part());
        assertEquals(7, last.bytes().length);
        assertTrue(last.lastPart());

        try (var file = java.nio.channels.FileChannel.open(directory.resolve("large.rows"), StandardOpenOption.WRITE)) {
            file.write(java.nio.ByteBuffer.wrap(new byte[] {1}), record.length - 1);
        }
        assertThrows(java.io.IOException.class, () -> RecapArchiveSectionFile.read(directory, "large", descriptor, 2));
    }

    @Test void pageCursorsAreScopedToViewerAttemptAndSection() {
        var cursors = new RecapPageCursor();
        var attempt = UUID.randomUUID();
        var viewer = UUID.randomUUID();
        var section = RecapArchiveSection.TIMELINE;
        String cursor = cursors.encode(attempt, viewer, section, 9);
        assertEquals(9, cursors.decode(attempt, viewer, section, cursor));
        assertEquals(-1, cursors.decode(UUID.randomUUID(), viewer, section, cursor));
        assertEquals(-1, cursors.decode(attempt, UUID.randomUUID(), section, cursor));
        assertEquals(-1, cursors.decode(attempt, viewer, RecapArchiveSection.PLAYERS, cursor));
    }

    private static void advanceUntil(MatchRecapArchive archive, BooleanSupplier ready) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!ready.getAsBoolean() && System.nanoTime() < deadline) {
            archive.advance();
            if (!ready.getAsBoolean()) Thread.sleep(10);
        }
        assertTrue(ready.getAsBoolean(), "Archive condition did not settle");
    }
}
