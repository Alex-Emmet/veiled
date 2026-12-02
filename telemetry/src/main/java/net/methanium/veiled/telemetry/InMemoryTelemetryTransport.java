package net.methanium.veiled.telemetry;

import io.sentry.*;
import io.sentry.transport.ITransport;
import io.sentry.transport.RateLimiter;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Explicit development transport. It never opens a network connection. */
public final class InMemoryTelemetryTransport {
    private final int maxItems;
    private final long maxBytes;
    private final List<byte[]> envelopes = new ArrayList<>();
    private long bytes, dropped;

    public InMemoryTelemetryTransport(int maxItems, long maxBytes) {
        if (maxItems < 1 || maxBytes < 1) throw new IllegalArgumentException("Invalid memory limits");
        this.maxItems = maxItems; this.maxBytes = maxBytes;
    }
    public synchronized List<byte[]> envelopes() { return envelopes.stream().map(byte[]::clone).toList(); }
    public synchronized long dropped() { return dropped; }

    ITransport create(ISerializer serializer) {
        return new ITransport() {
            @Override public void send(SentryEnvelope envelope, Hint hint) throws IOException {
                var output = new ByteArrayOutputStream();
                try { serializer.serialize(envelope, new java.io.FilterOutputStream(output) {
                    private long count;
                    @Override public void write(int value) throws IOException {
                        if (++count > maxBytes) throw new IOException("Envelope too large"); out.write(value);
                    }
                    @Override public void write(byte[] data, int offset, int length) throws IOException {
                        if (length > maxBytes - count) throw new IOException("Envelope too large");
                        count += length; out.write(data, offset, length);
                    }
                }); } catch (Exception failure) {
                    synchronized (InMemoryTelemetryTransport.this) { dropped++; }
                    throw new IOException("Envelope serialization failed", failure);
                }
                synchronized (InMemoryTelemetryTransport.this) {
                    if (envelopes.size() >= maxItems || output.size() > maxBytes - bytes) { dropped++; return; }
                    byte[] data = output.toByteArray(); envelopes.add(data); bytes += data.length;
                }
            }
            @Override public void flush(long timeout) { }
            @Override public RateLimiter getRateLimiter() { return null; }
            @Override public void close(boolean flush) { }
            @Override public void close() { }
        };
    }
}
