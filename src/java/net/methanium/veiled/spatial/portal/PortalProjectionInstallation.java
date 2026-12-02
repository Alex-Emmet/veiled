package net.methanium.veiled.spatial.portal;

import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.spatial.portal.PortalProjectionHeader.Address;

public final class PortalProjectionInstallation implements AutoCloseable {
    public enum State { WAITING, INSTALLED, CANCELLED, FAILED }
    public record Receipt(UUID request, PortalProjectionHeader header, Address address) {
        public Receipt {
            Objects.requireNonNull(request);
            Objects.requireNonNull(header);
            Objects.requireNonNull(address);
        }
    }

    private final Object connection;
    private final UUID request;
    private final PortalProjectionHeader header;
    private final Set<Address> required;
    private final Set<Address> installed = new HashSet<>();
    private AutoCloseable ownership;
    private State state = State.WAITING;
    private boolean transportReceived;

    public PortalProjectionInstallation(Object connection, UUID request, PortalProjectionHeader header,
            Set<Address> required, AutoCloseable ownership) {
        this.connection = Objects.requireNonNull(connection);
        this.request = Objects.requireNonNull(request);
        this.header = Objects.requireNonNull(header);
        this.ownership = Objects.requireNonNull(ownership);
        if (required.isEmpty() || required.size() > 128 || required.stream().anyMatch(address -> !header.coverage().contains(address)))
            throw new IllegalArgumentException("Invalid required portal coverage");
        this.required = Set.copyOf(required);
    }

    public void transportReceived(Object connection, UUID request) {
        if (state == State.WAITING && connection == this.connection && request.equals(this.request)) transportReceived = true;
    }

    public boolean installed(Object connection, Receipt receipt) {
        if (state != State.WAITING || connection != this.connection || !receipt.request().equals(request)
                || !receipt.header().equals(header) || !required.contains(receipt.address())) return false;
        installed.add(receipt.address());
        if (installed.size() == required.size()) {
            state = State.INSTALLED;
            release();
        }
        return true;
    }

    public void revalidate(Object currentConnection, PortalProjectionHeader currentHeader) {
        if (connection != currentConnection || !header.equals(currentHeader)) close();
    }

    public State state() { return state; }
    public boolean transportReceived() { return transportReceived; }
    public int remaining() { return required.size() - installed.size(); }

    public void fail() {
        if (state != State.WAITING) return;
        state = State.FAILED;
        release();
    }

    @Override public void close() {
        if (state == State.CANCELLED || state == State.FAILED) return;
        state = State.CANCELLED;
        release();
    }

    private void release() {
        var lease = ownership;
        ownership = null;
        if (lease == null) return;
        try { lease.close(); }
        catch (Exception failure) { throw new IllegalStateException("Could not release portal installation ownership", failure); }
    }
}
