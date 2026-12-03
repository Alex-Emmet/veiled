package net.methanium.veiled.spatial.portal;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.spatial.SpatialContextId;
import net.methanium.veiled.spatial.portal.PortalProjectionHeader.Address;
import net.methanium.veiled.spatial.portal.PortalProjectionPage.Row;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;

public final class PortalProjectionCache {
    public enum Availability { UNKNOWN, UNPROTECTED, PROTECTED }
    public record Lookup(Availability availability, Row geometry, int policyFlags, boolean ownerOverride) {}
    private record Installed(Map<BlockPos, Row> geometry, Map<BlockPos, Row> policy, Map<BlockPos, Row> overlay) {}
    private static final int MAX_PAGES = PortalProjectionHeader.MAX_WINDOW_PAGES;
    private static final int MAX_REQUESTS = 32;
    private UUID connection, loadingRequest, match;
    private SpatialContextId context;
    private long sequence;
    private Identifier dimension;
    private PortalProjectionHeader header;
    private PortalProjectionKey latestIdentity;
    private final LinkedHashMap<Address, Installed> pages = new LinkedHashMap<>(16, .75f, true);
    private final Set<Address> requests = new LinkedHashSet<>();
    private Set<Address> pinned = Set.of();

    public void begin(UUID connection, UUID loadingRequest, UUID match, SpatialContextId context, long sequence, Identifier dimension) {
        if (connection.equals(this.connection) && loadingRequest.equals(this.loadingRequest) && match.equals(this.match) && context.equals(this.context)
                && sequence == this.sequence && dimension.equals(this.dimension)) return;
        clear();
        this.connection = java.util.Objects.requireNonNull(connection);
        this.loadingRequest = java.util.Objects.requireNonNull(loadingRequest);
        this.match = java.util.Objects.requireNonNull(match);
        this.context = java.util.Objects.requireNonNull(context);
        this.sequence = sequence;
        this.dimension = java.util.Objects.requireNonNull(dimension);
    }

    public boolean header(UUID connection, UUID loadingRequest, PortalProjectionHeader next) {
        var key = next.key();
        if (!connection.equals(this.connection) || !loadingRequest.equals(this.loadingRequest) || !key.matchId().equals(match) || !key.contextId().equals(context)
                || key.contextSequence() != sequence || !next.dimension().equals(dimension)) return false;
        if (latestIdentity != null && (key.geometryRevision() < latestIdentity.geometryRevision()
                || key.policyRevision() < latestIdentity.policyRevision() || key.audienceGeneration() < latestIdentity.audienceGeneration()
                || header == null && key.equals(latestIdentity))) return false;
        if (header != null) {
            var previous = header.key();
            if (key.equals(previous)) {
                if (next.equals(header)) return true;
                clearPages();
                header = null;
                return false;
            }
            boolean geometry = key.geometryRevision() == previous.geometryRevision()
                && next.geometryRoot().equals(header.geometryRoot()) && next.coverage().equals(header.coverage());
            boolean policy = geometry && key.policyRevision() == previous.policyRevision()
                && next.policyRoot().equals(header.policyRoot());
            pages.replaceAll((address, page) -> new Installed(geometry ? page.geometry() : null,
                policy ? page.policy() : null, null));
            if (!geometry) pages.clear();
            pinned = Set.of();
        }
        header = next;
        latestIdentity = key;
        requests.clear();
        return true;
    }

    public Optional<Address> install(UUID connection, UUID loadingRequest, PortalProjectionPage page) throws IOException {
        if (!connection.equals(this.connection) || !loadingRequest.equals(this.loadingRequest) || header == null || !page.authenticated(header)) return Optional.empty();
        var decoded = page.decode();
        var previous = pages.getOrDefault(page.address(), new Installed(null, null, null));
        var next = switch (page.kind()) {
            case GEOMETRY -> new Installed(decoded, previous.policy(), previous.overlay());
            case POLICY -> new Installed(previous.geometry(), decoded, previous.overlay());
            case OVERLAY -> new Installed(previous.geometry(), previous.policy(), decoded);
        };
        if (next.geometry() != null && next.policy() != null && !next.geometry().keySet().equals(next.policy().keySet())
                || next.geometry() != null && next.overlay() != null && !next.geometry().keySet().containsAll(next.overlay().keySet())) {
            pages.remove(page.address());
            demand(page.address());
            throw new IOException("Portal policy page does not match its geometry");
        }
        pages.put(page.address(), next);
        if (pages.size() > MAX_PAGES) {
            for (var entries = pages.keySet().iterator(); entries.hasNext();) {
                if (pinned.contains(entries.next())) continue;
                entries.remove();
                break;
            }
        }
        if (!complete(next) || !pages.containsKey(page.address())) return Optional.empty();
        requests.remove(page.address());
        return Optional.of(page.address());
    }

    private static boolean complete(Installed page) {
        return page != null && page.geometry() != null && page.policy() != null && page.overlay() != null;
    }

    public Lookup lookup(BlockPos lower) {
        var address = Address.containing(lower);
        if (header == null) return new Lookup(Availability.UNKNOWN, null, 0, false);
        if (!header.coverage().contains(address)) {
            var availability = header.format() == PortalProjectionHeader.WINDOW_FORMAT ? Availability.UNKNOWN : Availability.UNPROTECTED;
            return new Lookup(availability, null, 0, false);
        }
        var page = pages.get(address);
        if (!complete(page)) {
            demand(address);
            return new Lookup(Availability.UNKNOWN, null, 0, false);
        }
        var geometry = page.geometry().get(lower);
        var policy = page.policy().get(lower);
        if (geometry == null || (policy.flags() & 1) == 0) return new Lookup(Availability.UNPROTECTED, null, 0, false);
        var overlay = page.overlay().get(lower);
        return new Lookup(Availability.PROTECTED, geometry, policy.flags(), overlay != null && (overlay.flags() & 1) != 0);
    }

    private void demand(Address address) {
        if (requests.size() < MAX_REQUESTS) requests.add(address);
    }

    public List<Address> pendingRequests(int allowance) {
        if (allowance < 0 || allowance > 8) throw new IllegalArgumentException("Invalid portal request allowance");
        return requests.stream().limit(allowance).toList();
    }

    public PortalProjectionHeader currentHeader() { return header; }

    public boolean readyFor(PortalProjectionHeader expected, Set<Address> required) {
        if (header == null || !header.equals(expected) || required.size() > MAX_PAGES) return false;
        boolean ready = true;
        for (var address : required) {
            if (!header.coverage().contains(address)) return false;
            if (complete(pages.get(address))) continue;
            demand(address);
            ready = false;
        }
        if (ready) pinned = Set.copyOf(required);
        return ready;
    }

    public void clear() {
        clearPages();
        connection = null;
        loadingRequest = null;
        match = null;
        context = null;
        dimension = null;
        header = null;
        latestIdentity = null;
        sequence = -1;
    }

    private void clearPages() {
        pages.clear();
        requests.clear();
        pinned = Set.of();
    }
}
