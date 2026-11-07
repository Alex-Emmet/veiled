package net.methanium.veiled.hosting.transport;

import java.util.*;

/** Cancellation closes resources adopted by an asynchronous operation even after it was closed. */
public final class OwnedResources implements AutoCloseable {
    private final List<AutoCloseable> resources=new ArrayList<>();
    private boolean closed;
    public synchronized <T extends AutoCloseable> T own(T resource) {
        if (!closed) { resources.add(resource); return resource; }
        try { resource.close(); } catch (Exception failure) { throw new IllegalStateException("Late resource cleanup failed",failure); }
        throw new IllegalStateException("Session is closed");
    }
    public synchronized boolean closed() { return closed; }
    @Override public void close() {
        List<AutoCloseable> snapshot;
        synchronized (this) { if (closed) return; closed=true; snapshot=new ArrayList<>(resources); resources.clear(); }
        RuntimeException failure=null;
        Collections.reverse(snapshot);
        for (var resource : snapshot) {
            try { resource.close(); }
            catch (Exception error) { if (failure==null) failure=new IllegalStateException("Session cleanup failed"); failure.addSuppressed(error); }
        }
        if (failure!=null) throw failure;
    }
}
