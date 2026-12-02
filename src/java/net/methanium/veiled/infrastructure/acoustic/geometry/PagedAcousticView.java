package net.methanium.veiled.infrastructure.acoustic.geometry;

import net.methanium.veiled.spatial.geometry.AcousticRoomId;
import net.minecraft.core.BlockPos;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.LinkedHashMap;
import java.util.Optional;

public final class PagedAcousticView implements AcousticGeometryView {
    private final PagedAcousticFile source;
    private final Pages resident;
    private final Pages worker;

    public PagedAcousticView(PagedAcousticFile source, long maxResidentBytes) {
        this(source, maxResidentBytes, 0);
    }

    PagedAcousticView(PagedAcousticFile source, long maxResidentBytes, long workerBytes) {
        if (maxResidentBytes < 128 || workerBytes != 0 && workerBytes < 128)
            throw new IllegalArgumentException("Acoustic residency cannot reserve an index entry");
        this.source = source;
        resident = new Pages(maxResidentBytes);
        worker = workerBytes == 0 ? resident : new Pages(workerBytes);
    }

    @Override
    public AcousticBounds bounds() { return source.descriptor().bounds(); }

    // Read on the worker so callers performing live geometry queries never wait for disk I/O.
    public void load(AcousticPageKey key) throws IOException {
        resident.load(key);
    }

    public boolean resident(AcousticPageKey key) { return resident.cached(key) != null; }

    private final class Pages {
        private final long limit;
        private long bytes;
        private final LinkedHashMap<AcousticPageKey, Optional<AcousticTopologyPage>> sections = new LinkedHashMap<>(16, .75f, true);

        Pages(long limit) { this.limit = limit; }

        synchronized Optional<AcousticTopologyPage> cached(AcousticPageKey key) { return sections.get(key); }

        Optional<AcousticTopologyPage> load(AcousticPageKey key) throws IOException {
            var cached = cached(key);
            if (cached != null) return cached;

            var page = source.readPage(key);
            long pageBytes = weight(page);
            if (pageBytes > limit) throw new IOException("Acoustic section exceeds its resident allowance: " + key);
            synchronized (this) {
                var concurrent = sections.get(key);
                if (concurrent != null) return concurrent;
                while (bytes > limit - pageBytes) bytes -= weight(sections.pollFirstEntry().getValue());
                sections.put(key, page);
                bytes += pageBytes;
            }
            return page;
        }
    }

    private static long weight(Optional<AcousticTopologyPage> page) {
        return 128L + (page.isEmpty() ? 0 : page.orElseThrow().estimatedBytes());
    }

    @Override
    public Sample sampleAt(BlockPos position) {
        return sample(cachedSection(position), position);
    }

    @Override
    public Sample sampleOnWorker(BlockPos position) {
        var cached = cachedSection(position);
        if (cached != null) return sample(cached, position);
        try {
            return sample(worker.load(AcousticPageKey.containing(position)), position);
        } catch (IOException failure) {
            throw new UncheckedIOException("Could not read acoustic section for " + position, failure);
        }
    }

    private static Sample sample(Optional<AcousticTopologyPage> cached, BlockPos position) {
        if (cached == null) return Pending.INSTANCE;
        if (cached.isEmpty()) return Ready.SOLID;

        var page = cached.orElseThrow();
        int cell = AcousticPageKey.localCell(position);
        return Ready.of(page.typeAt(cell), page.portalAt(cell));
    }

    @Override
    public RoomMembership lookupRoom(BlockPos position) {
        return room(cachedSection(position), position);
    }

    public RoomMembership lookupRoomOnWorker(BlockPos position) {
        var cached = cachedSection(position);
        if (cached == null) {
            try {
                cached = worker.load(AcousticPageKey.containing(position));
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
        }
        return room(cached, position);
    }

    private static RoomMembership room(Optional<AcousticTopologyPage> cached, BlockPos position) {
        if (cached == null) return PendingRoom.INSTANCE;
        if (cached.isEmpty()) return KnownRoom.NONE;

        long room = cached.orElseThrow().roomAt(AcousticPageKey.localCell(position));
        return room == AcousticTopologyPage.NO_ROOM ? KnownRoom.NONE : new KnownRoom(new AcousticRoomId(room));
    }

    private Optional<AcousticTopologyPage> cachedSection(BlockPos position) {
        if (!bounds().contains(position.getX(), position.getY(), position.getZ())) return Optional.empty();
        return resident.cached(AcousticPageKey.containing(position));
    }
}
