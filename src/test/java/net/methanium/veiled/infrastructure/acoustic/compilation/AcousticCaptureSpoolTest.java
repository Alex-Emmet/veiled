package net.methanium.veiled.infrastructure.acoustic.compilation;

import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticClassifierTest;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticPageKey;
import net.methanium.veiled.infrastructure.world.worker.VeiledWorkerScheduler.CaptureCredits;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.Strategy;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.List;
import java.util.stream.LongStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AcousticCaptureSpoolTest {
    @BeforeAll static void bootstrap() { AcousticClassifierTest.loadActualClassificationTags(); }

    @Test
    void batchesWaitForWorkerAndPreserveDetachedBlockStates() {
        var worker = new ArrayDeque<Runnable>();
        var spool = new AcousticCaptureSpool(worker::addLast);
        var palette = palette();
        var original = Blocks.OAK_STAIRS.defaultBlockState();
        palette.set(2, 1, 3, original);
        var snapshot = new AcousticSectionSnapshot(palette);
        palette.set(2, 1, 3, Blocks.WATER.defaultBlockState());

        var keys = LongStream.range(0, AcousticCaptureSpool.BATCH_SECTIONS).map(y -> SectionPos.asLong(-1, (int) y, -2)).boxed().toList();
        spool.submit(keys.stream().map(key -> new AcousticCaptureSpool.Section(key, snapshot)).toList(), reserveBatch());
        assertFalse(spool.ready());
        try (var rejected = reserveBatch()) {
            assertThrows(IllegalStateException.class, () -> spool.submit(List.of(new AcousticCaptureSpool.Section(0, snapshot)), rejected));
        }
        assertThrows(IllegalStateException.class, spool::seal);
        worker.removeFirst().run();
        assertTrue(spool.ready());

        var source = spool.seal();
        assertEquals(keys, source.keySet().stream().toList());
        assertSame(original, source.section(new AcousticPageKey(-1, 7, -2)).stateAt(-14, 113, -29));
        assertTrue(spool.retireOnWorker().isDone());
        assertThrows(IllegalStateException.class, () -> source.get(keys.getFirst()));
    }

    @Test
    void cancellationWaitsForQueuedWritingAndRetiresWithoutSealing() {
        var worker = new ArrayDeque<Runnable>();
        var spool = new AcousticCaptureSpool(worker::addLast);
        spool.submit(List.of(new AcousticCaptureSpool.Section(0, new AcousticSectionSnapshot(palette()))), reserveBatch());
        var settled = spool.retireAsync();
        assertFalse(settled.isDone());
        assertSame(settled, spool.retireAsync());

        worker.removeFirst().run();
        assertFalse(settled.isDone());
        worker.removeFirst().run();
        settled.join();
        assertThrows(IllegalStateException.class, spool::seal);
        assertTrue(worker.isEmpty());
    }

    @Test
    void sharedCaptureCreditsRemainHeldUntilQueuedEncoderReturns() {
        var worker = new ArrayDeque<Runnable>();
        var credits = new CaptureCredits(1, AcousticCaptureSpool.BATCH_BYTES);
        var spool = new AcousticCaptureSpool(worker::addLast);
        var reserved = credits.tryReserve();
        spool.submit(List.of(new AcousticCaptureSpool.Section(0, new AcousticSectionSnapshot(palette()))), reserved);
        org.junit.jupiter.api.Assertions.assertNull(credits.tryReserve());

        var settled = spool.retireAsync();
        org.junit.jupiter.api.Assertions.assertNull(credits.tryReserve());
        worker.removeFirst().run();
        try (var returned = credits.tryReserve()) {
            org.junit.jupiter.api.Assertions.assertNotNull(returned);
        }
        worker.removeFirst().run();
        settled.join();
    }

    private static CaptureCredits.Reservation reserveBatch() {
        var credits = new CaptureCredits(1, AcousticCaptureSpool.BATCH_BYTES);
        return credits.tryReserve();
    }

    private static PalettedContainer<net.minecraft.world.level.block.state.BlockState> palette() {
        return new PalettedContainer<>(Blocks.AIR.defaultBlockState(), Strategy.createForBlockStates(Block.BLOCK_STATE_REGISTRY));
    }
}
