package net.methanium.veiled.client.recap;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayDeque;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
    private static final long MAX_ROW_BYTES = 4L << 20;
    private static final long REFERENCE_BYTES = 4L << 20;
    private static final int MAX_REFERENCES = 192;

    public enum ReferenceState { NOT_REQUESTED, LOADING, PRESENT, ABSENT, FAILED }

    @FunctionalInterface
    interface Reader<T> { T read(RecapArchiveSection section, InputStream input) throws IOException; }

    public record Row<T>(long ordinal, T value, long encodedBytes, String before, String after) {}

    private record Key(RecapArchiveSection section, String identity) {}

    private final class Window {
        final ArrayDeque<Row<T>> rows = new ArrayDeque<>();
        long bytes;
        Demand demand;
        String queuedSeek;
        boolean exhausted;
    }

    private final class Reference {
        List<Row<T>> rows = List.of();
        long bytes;
        ReferenceState state = ReferenceState.LOADING;
    }

    private final class Demand {
        final RecapArchiveSection section;
        final Window window;
        final Reference reference;
        final boolean backward;
        boolean seek;
        final ArrayDeque<Row<T>> results = new ArrayDeque<>();
        String identity;
        String cursor;
        String before = "";
        long row = -1, ordinal = -1, part, rowBytes, resultBytes;
        int remaining, retries;

        Demand(RecapArchiveSection section, Window window, Reference reference, boolean backward,
                String identity, String cursor, int remaining, long row) {
            this.section = section;
            this.window = window;
            this.reference = reference;
            this.backward = backward;
            seek = window != null && !identity.isEmpty();
            this.identity = identity;
            this.cursor = cursor;
            this.remaining = remaining;
            this.row = row;
        }

        RecapArchiveWire.Address address() {
            return new RecapArchiveWire.Address(manifest.attempt(), section, identity, cursor);
        }
    }

    private final Reader<T> records;
    private final RecapArchiveManifestPayload manifest;
    private final EnumMap<RecapArchiveSection, Window> windows = new EnumMap<>(RecapArchiveSection.class);
    private final EnumMap<RecapArchiveSection, RecapArchiveManifestPayload.Section> descriptors = new EnumMap<>(RecapArchiveSection.class);
    private final Map<Key, Reference> references = new LinkedHashMap<>(16, 0.75f, true);
    private final ArrayDeque<Demand> demands = new ArrayDeque<>();
    private final long connection = ClientMatchRecapStore.generation();
    private ClientRecapPageReader reader = new ClientRecapPageReader();
    private Demand pending;
    private long requestedAt;
    private long retryAt;
    private long version;
    private boolean decoding, failed, restart, closed;

    ClientRecapPageSession(RecapArchiveManifestPayload manifest, Reader<T> records) {
        this.manifest = manifest;
        this.records = records;
        for (var descriptor : manifest.sections()) {
            descriptors.put(descriptor.id(), descriptor);
            var window = new Window();
            window.exhausted = descriptor.rows() == 0;
            windows.put(descriptor.id(), window);
        }
    }

    public RecapArchiveManifestPayload manifest() { return manifest; }
    public long version() { return version; }
    public boolean failed() { return failed; }
    public boolean restart() { return restart; }

    public List<Row<T>> window(RecapArchiveSection id) {
        return List.copyOf(windows.get(id).rows);
    }

    public boolean available(RecapArchiveSection id) {
        var window = windows.get(id);
        return window.demand == null && (!window.rows.isEmpty() || window.exhausted);
    }

    public void load(RecapArchiveSection id, int rows) {
        var window = windows.get(id);
        if (window.demand != null || window.exhausted) return;
        var last = window.rows.peekLast();
        if (last != null && last.after().isEmpty()) return;
        window.demand = new Demand(id, window, null, false, "", last == null ? "" : last.after(),
            Math.clamp(rows, 1, WINDOW_ROWS), last == null ? 0 : last.ordinal() + 1);
        demands.addLast(window.demand);
    }

    public void loadPrevious(RecapArchiveSection id, int rows) {
        var window = windows.get(id);
        var first = window.rows.peekFirst();
        if (window.demand != null || first == null || first.before().isEmpty()) return;
        window.demand = new Demand(id, window, null, true, "", first.before(),
            Math.clamp(rows, 1, WINDOW_ROWS), first.ordinal() - 1);
        demands.addFirst(window.demand);
    }

    void seekTimeline(String identity) {
        var window = windows.get(RecapArchiveSection.TIMELINE);
        if (window.demand != null) {
            window.queuedSeek = identity;
            return;
        }
        window.demand = new Demand(RecapArchiveSection.TIMELINE, window, null, false, identity, "", 16, -1);
        demands.addFirst(window.demand);
    }

    public ReferenceState reference(RecapArchiveSection id, String identity) {
        var key = new Key(id, identity);
        var existing = references.get(key);
        if (existing != null) return existing.state;
        if (identity.isEmpty() || identity.length() > 512 || !id.direct()) return ReferenceState.ABSENT;
        trimReferences(MAX_REFERENCES - 1);
        if (references.size() >= MAX_REFERENCES) return ReferenceState.NOT_REQUESTED;

        var entry = new Reference();
        references.put(key, entry);
        if (descriptors.get(id).rows() == 0) return entry.state = ReferenceState.ABSENT;
        demands.addLast(new Demand(id, null, entry, false, identity, "", Integer.MAX_VALUE, -1));
        return entry.state;
    }

    public void retryReference(RecapArchiveSection id, String identity) {
        var key = new Key(id, identity);
        var entry = references.get(key);
        if (entry != null && entry.state == ReferenceState.FAILED) references.remove(key);
        reference(id, identity);
    }

    List<Row<T>> resolved(RecapArchiveSection id, String identity) {
        var reference = references.get(new Key(id, identity));
        return reference == null ? List.of() : reference.rows;
    }

    void tick() {
        if (closed || !ClientPlayNetworking.canSend(RequestRecapPagePayload.TYPE)) return;
        long now = System.nanoTime();
        if (pending != null) {
            if (!decoding && now - requestedAt >= RecapRetryPolicy.TIMEOUT_NANOS) retry(false);
            return;
        }
        if (now < retryAt || demands.isEmpty()) return;

        pending = demands.getFirst();
        requestedAt = now;
        ClientPlayNetworking.send(new RequestRecapPagePayload(pending.address()));
    }

    void receive(RecapArchivePagePayload page) {
        var demand = pending;
        if (closed || decoding || demand == null || !page.address().equals(demand.address())) return;
        switch (page.status()) {
            case RESTART -> {
                restart = true;
                close();
                return;
            }
            case BUSY -> {
                retry(false);
                return;
            }
            case FAILED -> {
                retry(false);
                return;
            }
            case ABSENT -> {
                if (demand.part != 0 || !demand.cursor.isEmpty()) retry(false);
                else if (demand.reference != null) finish(demand, ReferenceState.ABSENT);
                else if (!demand.identity.isEmpty()) {
                    finish(demand, ReferenceState.ABSENT);
                    load(demand.section, 16);
                } else {
                    demand.window.exhausted = true;
                    finish(demand, ReferenceState.ABSENT);
                }
                return;
            }
            case PRESENT -> {}
        }

        var descriptor = descriptors.get(demand.section);
        if (page.row() >= descriptor.rows() || page.ordinal() >= descriptor.pages() || demand.part != page.part()
                || demand.row >= 0 && demand.row != page.row() || demand.ordinal >= 0 && demand.ordinal != page.ordinal()
                || !page.lastPart() && page.nextCursor().isEmpty()
                || page.part() > 0 && !page.previousCursor().isEmpty()
                || demand.rowBytes + page.size() > Math.min(descriptor.bytes(), MAX_ROW_BYTES)
                || demand.reference != null && demand.resultBytes + demand.rowBytes + page.size() > REFERENCE_BYTES) {
            retry(true);
            return;
        }
        var submission = reader.receive(page, input -> records.read(demand.section, input));
        if (!submission.admitted()) {
            retry(false);
            return;
        }

        var client = Minecraft.getInstance();
        decoding = true;
        submission.completion().whenComplete((value, failure) -> client.execute(() -> {
            if (closed || ClientMatchRecapStore.generation() != connection || pending != demand) return;
            decoding = false;
            if (failure != null) {
                retry(true);
                return;
            }
            pending = null;
            demand.retries = 0;
            if (page.part() == 0) demand.before = page.previousCursor();
            demand.rowBytes += page.size();
            demand.cursor = page.nextCursor();
            if (demand.window != null) demand.identity = "";
            demand.row = page.row();
            demand.ordinal = page.ordinal() + 1;
            if (!page.lastPart()) {
                demand.part++;
                return;
            }

            var row = new Row<>(page.row(), value.orElseThrow(), demand.rowBytes, demand.before, page.nextCursor());
            if (demand.window != null) cache(demand, row);
            else {
                demand.results.add(row);
                demand.resultBytes += row.encodedBytes();
            }
            demand.rowBytes = 0;
            demand.part = 0;
            if (demand.backward) {
                demand.cursor = row.before();
                demand.row--;
                demand.ordinal = -1;
            } else {
                demand.row++;
            }
            if (--demand.remaining == 0 || demand.cursor.isEmpty()) finish(demand, ReferenceState.PRESENT);
            else if (demand.window != null) {
                demands.removeFirst();
                demands.addLast(demand);
            }
        }));
    }

    private void cache(Demand demand, Row<T> row) {
        var window = demand.window;
        if (demand.seek) {
            demand.seek = false;
            window.rows.clear();
            window.bytes = 0;
        }
        if (demand.backward) window.rows.addFirst(row);
        else window.rows.addLast(row);
        window.bytes += row.encodedBytes();
        while (window.rows.size() > 1 && (window.rows.size() > WINDOW_ROWS || window.bytes > WINDOW_BYTES)) {
            window.bytes -= (demand.backward ? window.rows.removeLast() : window.rows.removeFirst()).encodedBytes();
        }
        version++;
    }

    private void finish(Demand demand, ReferenceState state) {
        pending = null;
        demands.removeFirst();
        if (demand.window != null) {
            var window = demand.window;
            window.demand = null;
            if (window.queuedSeek != null) {
                String identity = window.queuedSeek;
                window.queuedSeek = null;
                seekTimeline(identity);
            }
        } else {
            var reference = demand.reference;
            reference.state = state;
            if (state == ReferenceState.PRESENT) {
                reference.rows = List.copyOf(demand.results);
                reference.bytes = demand.resultBytes;
            }
            trimReferences(MAX_REFERENCES);
        }
        version++;
    }

    private void trimReferences(int limit) {
        long bytes = references.values().stream().mapToLong(value -> value.bytes).sum();
        var entries = references.values().iterator();
        while (entries.hasNext() && (references.size() > limit || bytes > REFERENCE_BYTES)) {
            var reference = entries.next();
            if (reference.state == ReferenceState.LOADING) continue;
            bytes -= reference.bytes;
            entries.remove();
        }
    }

    private void retry(boolean invalidReader) {
        var demand = pending;
        pending = null;
        if (!invalidReader && ++demand.retries < RecapRetryPolicy.MAX_ATTEMPTS) {
            retryAt = System.nanoTime() + RecapRetryPolicy.backoff(demand.retries);
            return;
        }
        reader.close();
        reader = new ClientRecapPageReader();
        finish(demand, ReferenceState.FAILED);
        if (demand.window != null) {
            failed = true;
            close();
        }
    }

    void close() {
        if (closed) return;
        closed = true;
        reader.close();
    }
}
