package net.methanium.veiled.server.recap;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.knowledge.information.delivery.Observation;
import net.methanium.veiled.game.knowledge.information.delivery.ObservationType;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.mechanics.action.effect.knowledge.PublicNoticeEffect;
import net.methanium.veiled.game.mechanics.meeting.voting.state.EffectiveVoteState;
import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteIntent;
import net.methanium.veiled.network.recap.RecapArchiveRecords;
import net.methanium.veiled.network.recap.RecapArchiveRow;
import net.methanium.veiled.network.recap.RecapArchiveSection;
import net.methanium.veiled.network.recap.RecapCodec;
import net.methanium.veiled.network.recap.RecapProtocol;
import net.methanium.veiled.presentation.recap.FinalMatchProjection;
import net.methanium.veiled.presentation.recap.MatchRecapProjector;
import net.methanium.veiled.presentation.recap.RecapHistoryFixture;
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
            assertNull(recovered.readPage(entry, stranger, RecapArchiveSection.PLAYERS, "", 0));
            assertNotNull(entry.legacy(player));
            var fragment = recovered.readLegacy(entry, observer, 0).completion().get(5, TimeUnit.SECONDS);
            assertEquals(entry.legacy(observer).bytes(), fragment.length);
        }
    }

    @Test void drainingAcknowledgesOnlyThePreviouslyAdmittedProjection() throws Exception {
        var fixture = new RecapHistoryFixture();
        var snapshot = fixture.session.historySnapshot();
        var result = snapshot.result();
        var key = new RecapKey(UUID.randomUUID(), result.matchId());
        var identity = new FinalMatchProjection.Identity(key.roomEpoch(), key.matchId(), result.throughFactId(),
            result.outcomeFactId(), 1);
        var projection = new FinalMatchProjection(identity, snapshot, fixture.session.content());
        var different = new FinalMatchProjection(new FinalMatchProjection.Identity(key.roomEpoch(), key.matchId(),
            result.throughFactId(), result.outcomeFactId(), 2), snapshot, fixture.session.content());
        try (var archive = new MatchRecapArchive(directory)) {
            var admitted = archive.capture(key, projection, Set.of(fixture.actor));
            var settled = archive.drain();
            assertSame(admitted, archive.capture(key, projection, Set.of()));
            assertEquals(Set.of(fixture.actor), admitted.audience());
            assertThrows(IllegalStateException.class, () -> archive.capture(key, different, Set.of(fixture.actor)));
            var newKey = new RecapKey(key.roomEpoch(), UUID.randomUUID());
            assertThrows(IllegalStateException.class,
                () -> archive.capture(newKey, recap(newKey.matchId(), fixture.actor, 1), Set.of(fixture.actor)));
            settled.get(5, TimeUnit.SECONDS);
        }
        try (var successor = new MatchRecapArchive(directory)) {
            advanceUntil(successor, () -> successor.latest(fixture.actor) != null);
            assertEquals(key, successor.latest(fixture.actor).key());
        }
    }

    @Test void durablePlayerPagesCrossLegacyRosterCapacity() throws Exception {
        var player = UUID.randomUUID();
        var key = new RecapKey(UUID.randomUUID(), UUID.randomUUID());
        int rosterSize = RecapProtocol.MAX_PLAYERS + 1;
        try (var archive = new MatchRecapArchive(directory)) {
            var entry = archive.capture(key, recap(key.matchId(), player, rosterSize), Set.of(player));
            advanceUntil(archive, () -> entry.state() == MatchRecapArchive.State.READY);
            assertNull(entry.legacy(player));

            var page = archive.readPage(entry, player, RecapArchiveSection.PLAYERS, "", rosterSize - 1L)
                .completion().get(5, TimeUnit.SECONDS);
            assertEquals(rosterSize - 2L, page.previous());
            assertEquals(rosterSize, page.end());
            var chunk = page.chunk();
            assertEquals(rosterSize - 1L, chunk.row());
            assertEquals(0, chunk.part());
            assertTrue(chunk.lastPart());
            assertTrue(chunk.bytes().length > 0);

            var direct = archive.readPage(entry, player, RecapArchiveSection.PLAYERS, new UUID(0, rosterSize - 1L).toString(), -1)
                .completion().get(5, TimeUnit.SECONDS);
            assertEquals(page.ordinal(), direct.ordinal());
            assertNull(direct.previous());
            var absent = archive.readPage(entry, player, RecapArchiveSection.PLAYERS, UUID.randomUUID().toString(), -1);
            assertNull(absent.completion().get(5, TimeUnit.SECONDS));
        }
    }

    @Test void timelineSeekFindsEarliestAuthorizedEvidenceRow() throws Exception {
        var player = UUID.randomUUID();
        var observer = UUID.randomUUID();
        var key = new RecapKey(UUID.randomUUID(), UUID.randomUUID());
        var initial = recap(key.matchId(), player, 1);
        var section = new RecapSectionId(1, RecapSectionKind.FREE_DAY, 1);
        var sentence = RecapMessage.of("result.veiled.value.number", new RecapMessage.Number(1));
        var rows = List.of(
            new RecapRow(1, section, sentence, List.of(), Optional.empty(), List.of(7L)),
            new RecapRow(2, section, sentence, List.of(), Optional.empty(), List.of(12L)));
        var data = new MatchRecap(initial.matchId(), initial.revision(), new RecapBounds(12, 12), initial.winningTeam(),
            false, initial.players(), initial.story(), rows);
        try (var archive = new MatchRecapArchive(directory)) {
            var entry = archive.capture(key, data, Set.of(player, observer));
            advanceUntil(archive, () -> entry.state() == MatchRecapArchive.State.READY);
            var seek = archive.readPage(entry, player, RecapArchiveSection.TIMELINE, "facts:12,7", -1)
                .completion().get(5, TimeUnit.SECONDS);
            assertEquals(0, seek.chunk().row());
            assertEquals(2, seek.end());
            assertEquals(PersonalResult.OBSERVER, entry.result(observer));
            assertNull(archive.readPage(entry, observer, RecapArchiveSection.TIMELINE, "facts:12,7", -1)
                .completion().get(5, TimeUnit.SECONDS));
            assertNull(archive.readPage(entry, UUID.randomUUID(), RecapArchiveSection.TIMELINE, "facts:12", -1));
        }
    }

    @Test void sealedFactsResumeAfterAnInterruptedProjectionAndRecoverBothAudiences() throws Exception {
        var history = new RecapHistoryFixture();
        var actor = history.actor;
        var target = history.target;
        var observer = UUID.randomUUID();
        var ledger = history.session.ledger();
        var selection = ledger.recordFact(history.night, history.selection());
        var effect = ledger.recordFact(history.night, history.poison(actor));
        var resolution = ledger.recordFact(history.night, history.resolution(effect.id()));
        var observation = ledger.recordFact(history.night, new Observation(ObservationType.COUNT_RESULT, actor, target,
            InformationValue.integer(4), InformationValue.integer(6)));
        var nomination = ledger.recordFact(history.meeting, history.nomination);
        var checkpoint = ledger.recordFact(history.meeting, history.checkpoint);
        ledger.publicDeclaration(1, new PublicNoticeEffect("public.title", "public.subtitle", "public argument"));
        var snapshot = history.session.historySnapshot();
        var key = new RecapKey(UUID.randomUUID(), snapshot.result().matchId());
        var identity = new FinalMatchProjection.Identity(key.roomEpoch(), key.matchId(), checkpoint.id(), 0, 1);
        var source = new FinalMatchProjection(identity, snapshot, history.session.content());

        var sections = Arrays.stream(RecapArchiveSection.values()).map(section -> Integer.toString(section.tag()))
            .collect(Collectors.toSet());
        var store = new RecapArchivePageStore(directory, sections);
        String name = key.roomEpoch() + "-" + key.matchId();
        var staging = Files.createDirectory(directory.resolve(".staging-" + name));
        var obstruction = Files.createDirectory(staging.resolve("11.rows"));
        assertThrows(IOException.class, () -> store.publish(key, 7, source,
            Map.of(actor, PersonalResult.NO_CONTEST, observer, PersonalResult.OBSERVER)));
        assertFalse(Files.exists(directory.resolve(name)));
        var completed = staging.resolve("10.rows");
        Files.setLastModifiedTime(completed, FileTime.from(Instant.ofEpochSecond(42)));
        Files.delete(obstruction);

        var recovered = new RecapArchivePageStore(directory, sections).recover().getFirst();
        assertEquals(7, recovered.manifest().sequence());
        assertEquals(FileTime.from(Instant.ofEpochSecond(42)), Files.getLastModifiedTime(recovered.directory().resolve("10.rows")));
        assertFalse(Files.exists(staging));
        try (var facts = RecapArchiveFacts.open(recovered.directory())) {
            for (var record : List.of(selection, effect, resolution, observation, checkpoint)) {
                assertEquals(record, facts.fact(record.id()).orElseThrow());
            }
        }

        var projected = new MatchRecapProjector().project(snapshot, history.session.content())
            .withPublicHistory(FinalMatchProjection.publicHistory(snapshot.publicHistory()));
        assertEquals(projected, RecapCodec.decode(Files.readAllBytes(recovered.directory().resolve("legacy.bin"))));
        var voting = store.page(recovered.projection(actor), "13", Long.toString(nomination.id()), -1);
        var row = assertInstanceOf(RecapArchiveRow.BallotVoter.class, RecapArchiveRecords.read(
            RecapArchiveSection.BALLOT_VOTERS, new ByteArrayInputStream(voting.chunk().bytes())));
        assertEquals(VoteIntent.YES, row.value().shown());
        assertEquals(EffectiveVoteState.NO, row.value().counted());
        assertNull(store.page(recovered.projection(observer), "13", Long.toString(nomination.id()), -1));
        assertNull(store.page(recovered.projection(observer), "1", actor.toString(), -1));
        assertEquals(0, recovered.projection(observer).manifest().terminalFact());
        assertNotNull(store.page(recovered.projection(observer), "16", "", -1));
        assertNull(recovered.projection(UUID.randomUUID()));
    }

    @Test void byteRetentionRevokesOldAudienceBeforeReclaimingFiles() throws Exception {
        var player = UUID.randomUUID();
        var room = UUID.randomUUID();
        var key = new RecapKey(room, UUID.randomUUID());
        try (var archive = new MatchRecapArchive(directory)) {
            var entry = archive.capture(key, recap(key.matchId(), player, 64), Set.of(player));
            advanceUntil(archive, () -> entry.state() == MatchRecapArchive.State.READY);
        }
        var sections = Arrays.stream(RecapArchiveSection.values()).map(section -> Integer.toString(section.tag()))
            .collect(Collectors.toSet());
        long archiveBytes = new RecapArchivePageStore(directory, sections).recover().getFirst().bytes();

        var next = new RecapKey(room, UUID.randomUUID());
        var archive = new MatchRecapArchive(directory, new RecapArchivePolicy(archiveBytes, 0));
        try {
            advanceUntil(archive, () -> archive.latest(player) != null);
            var old = archive.find(key, player);
            var queued = archive.readPage(old, player, RecapArchiveSection.PLAYERS, player.toString(), -1);
            assertNotNull(queued.completion().get(5, TimeUnit.SECONDS));
            var entry = archive.capture(next, recap(next.matchId(), player, 1), Set.of(player));
            advanceUntil(archive, () -> entry.state() == MatchRecapArchive.State.READY);
            assertNull(archive.find(key, player));
            assertNull(archive.readPage(old, player, RecapArchiveSection.PLAYERS, "", 0));
            assertEquals(next, archive.latest(player).key());
        } finally {
            archive.drain().get(5, TimeUnit.SECONDS);
        }
    }

    @Test void largeRowsContinueAcrossAuthenticatedPages() throws Exception {
        byte[] record = new byte[2 * RecapArchiveSectionFile.PAGE_BYTES + 7];
        var descriptor = RecapArchiveSectionFile.write(directory, "large", writer -> writer.write(out -> out.write(record)), (identity, evidence, row, first, end) -> {});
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
        String cursor = cursors.encode(attempt, viewer, section, "12", -9);
        assertEquals(-9, cursors.decode(attempt, viewer, section, "12", cursor));
        assertEquals(0, cursors.decode(UUID.randomUUID(), viewer, section, "12", cursor));
        assertEquals(0, cursors.decode(attempt, UUID.randomUUID(), section, "12", cursor));
        assertEquals(0, cursors.decode(attempt, viewer, RecapArchiveSection.PLAYERS, "12", cursor));
        assertEquals(0, cursors.decode(attempt, viewer, section, "13", cursor));
    }

    private static void advanceUntil(MatchRecapArchive archive, BooleanSupplier ready) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while (!ready.getAsBoolean() && System.nanoTime() < deadline) {
            archive.advance();
            if (!ready.getAsBoolean()) Thread.sleep(10);
        }
        assertTrue(ready.getAsBoolean(), "Archive condition did not settle");
    }
}
