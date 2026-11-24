package net.methanium.veiled.client.recap;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayDeque;
import java.util.EnumMap;
import java.util.List;
import java.util.concurrent.CompletionException;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.network.recap.RecapArchiveManifestPayload;
import net.methanium.veiled.network.recap.RecapArchivePagePayload;
import net.methanium.veiled.network.recap.RecapArchiveSection;
import net.methanium.veiled.network.recap.RecapArchiveWire;
import net.methanium.veiled.network.recap.RequestRecapPagePayload;
import net.minecraft.client.Minecraft;

public final class ClientRecapPageSession<T> {
    private static final int WINDOW_ROWS = 32;
    private static final long WINDOW_BYTES = 1L << 20;
    private static final List<RecapArchiveSection> DISPLAY_SECTIONS = List.of(RecapArchiveSection.TITLE,
        RecapArchiveSection.TIMELINE, RecapArchiveSection.SUBTITLES, RecapArchiveSection.PLAYERS,
        RecapArchiveSection.ROLES, RecapArchiveSection.SETTINGS);

    @FunctionalInterface
    interface Reader<T> { T read(RecapArchiveSection section, InputStream input) throws IOException; }

    public record Row<T>(long ordinal, T value, long encodedBytes) {}

    private final class Section {
        final RecapArchiveManifestPayload.Section descriptor;
        final ArrayDeque<Row<T>> window = new ArrayDeque<>();
        long page, row, part, wanted, currentBytes, cacheBytes, transferred;
        String cursor = "";

        Section(RecapArchiveManifestPayload.Section descriptor) {
            this.descriptor = descriptor;
        }

        void cache(T value) {
            window.addLast(new Row<>(row, value, currentBytes));
            cacheBytes += currentBytes;
            while (window.size() > 1 && (window.size() > WINDOW_ROWS || cacheBytes > WINDOW_BYTES)) {
                cacheBytes -= window.removeFirst().encodedBytes();
            }
            currentBytes = 0;
        }
    }

    private final Reader<T> records;
    private final RecapArchiveManifestPayload manifest;
    private final EnumMap<RecapArchiveSection, Section> sections = new EnumMap<>(RecapArchiveSection.class);
    private final long connection = ClientMatchRecapStore.generation();
    private final ClientRecapPageReader reader = new ClientRecapPageReader();
    private Section pending;
    private long requestedAt;
    private long retryAt;
    private long version;
    private boolean decoding, failed, closed;

    ClientRecapPageSession(RecapArchiveManifestPayload manifest, Reader<T> records) {
        this.manifest = manifest;
        this.records = records;
        manifest.sections().forEach(descriptor -> sections.put(descriptor.id(), new Section(descriptor)));
    }

    public RecapArchiveManifestPayload manifest() { return manifest; }
    public long version() { return version; }
    public boolean failed() { return failed; }

    public List<Row<T>> window(RecapArchiveSection id) {
        return List.copyOf(sections.get(id).window);
    }

    public boolean hasMore(RecapArchiveSection id) {
        var section = sections.get(id);
        return section.row < section.descriptor.rows();
    }

    public boolean loading(RecapArchiveSection id) {
        return !failed && sections.get(id).row < sections.get(id).wanted;
    }

    public void load(RecapArchiveSection id, int rows) {
        var section = sections.get(id);
        if (section.row < section.wanted) return;
        long remaining = section.descriptor.rows() - section.row;
        section.wanted = section.row + Math.min(remaining, Math.clamp(rows, 1, WINDOW_ROWS));
    }

    void tick() {
        if (closed || failed || !ClientPlayNetworking.canSend(RequestRecapPagePayload.TYPE)) return;
        long now = System.nanoTime();
        if (pending != null) {
            if (!decoding && now - requestedAt >= RecapRetryPolicy.TIMEOUT_NANOS) fail();
            return;
        }
        if (now < retryAt) return;

        Section wanted = null;
        for (var id : DISPLAY_SECTIONS) {
            var section = sections.get(id);
            if (section.part > 0) {
                wanted = section;
                break;
            }
            if (wanted == null && section.row < section.wanted) wanted = section;
        }
        if (wanted == null) return;

        pending = wanted;
        requestedAt = now;
        ClientPlayNetworking.send(new RequestRecapPagePayload(
            new RecapArchiveWire.Address(manifest.attempt(), pending.descriptor.id(), pending.cursor)));
    }

    void receive(RecapArchivePagePayload page) {
        var address = page.address();
        if (closed || failed || decoding || pending == null || !address.attempt().equals(manifest.attempt())
                || pending.descriptor.id() != address.section() || !pending.cursor.equals(address.cursor())
                || pending.page != page.ordinal()) return;
        if (pending.row != page.row() || pending.part != page.part()
                || page.size() > pending.descriptor.bytes() - pending.transferred
                || (pending.page + 1 == pending.descriptor.pages()) != page.nextCursor().isEmpty()
                || page.nextCursor().isEmpty() && (!page.lastPart() || pending.row + 1 != pending.descriptor.rows()
                    || pending.transferred + page.size() != pending.descriptor.bytes())) {
            fail();
            return;
        }
        var submission = reader.receive(page, input -> records.read(address.section(), input));
        if (!submission.admitted()) {
            pending = null;
            retryAt = System.nanoTime() + RecapRetryPolicy.backoff(1);
            return;
        }

        var section = pending;
        var client = Minecraft.getInstance();
        decoding = true;
        submission.completion().whenComplete((value, failure) -> client.execute(() -> {
            if (closed || ClientMatchRecapStore.generation() != connection || pending != section) return;
            decoding = false;
            pending = null;
            if (failure != null) {
                fail();
                return;
            }
            section.currentBytes += page.size();
            section.transferred += page.size();
            section.page++;
            section.cursor = page.nextCursor();
            if (page.lastPart()) {
                section.cache(value.orElseThrow());
                section.row++;
                section.part = 0;
                version++;
            } else section.part++;
        }));
    }

    void fail() {
        failed = true;
        version++;
        close();
    }

    void close() {
        if (closed) return;
        closed = true;
        reader.close();
    }
}
