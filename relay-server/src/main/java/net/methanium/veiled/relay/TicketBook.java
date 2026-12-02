package net.methanium.veiled.relay;

import net.methanium.veiled.hosting.protocol.admission.SecretToken;
import net.methanium.veiled.hosting.protocol.admission.TicketPurpose;
import net.methanium.veiled.hosting.protocol.session.PeerId;
import net.methanium.veiled.hosting.protocol.session.SessionKey;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.*;
import java.util.function.LongSupplier;
import net.methanium.veiled.hosting.protocol.*;

public final class TicketBook {
    private static final int EXPIRATIONS_PER_PASS = 64;

    public record Binding(SessionKey session, long controllerEpoch, PeerId peerId, TicketPurpose purpose) {
        public Binding {
            Objects.requireNonNull(session);
            Objects.requireNonNull(peerId);
            Objects.requireNonNull(purpose);
            if (controllerEpoch < 0) throw new IllegalArgumentException("Invalid epoch");
        }
    }
    private record Grant(Binding binding, long issuedAt) {}
    private final LinkedHashMap<String, Grant> grants = new LinkedHashMap<>();
    private final Map<SessionKey, Map<PeerId, Set<String>>> bySession = new HashMap<>();
    private final SecureRandom random;
    private final LongSupplier clock;
    private final long ttl;
    private final int maximum;

    public TicketBook(SecureRandom random, LongSupplier clock, Duration ttl, int maximum) {
        this.random = Objects.requireNonNull(random);
        this.clock = Objects.requireNonNull(clock);
        this.ttl = ttl.toNanos();
        if (this.ttl <= 0 || maximum <= 0) throw new IllegalArgumentException("Invalid ticket limits");
        this.maximum = maximum;
    }

    public synchronized SecretToken issue(Binding binding) {
        Objects.requireNonNull(binding);
        long now = clock.getAsLong();
        expire(now);
        if (grants.size() >= maximum) throw new IllegalStateException("Ticket capacity reached");
        for (int attempt = 0; attempt < 32; attempt++) {
            var token = SecretToken.generate(random);
            String digest = token.digest();
            if (grants.putIfAbsent(digest, new Grant(binding, now)) == null) {
                bySession.computeIfAbsent(binding.session(), ignored -> new HashMap<>())
                    .computeIfAbsent(binding.peerId(), ignored -> new HashSet<>()).add(digest);
                return token;
            }
        }
        throw new IllegalStateException("Could not allocate capability");
    }

    public synchronized Optional<Binding> consume(SecretToken token, TicketPurpose purpose) {
        Objects.requireNonNull(purpose);
        String digest = token.digest();
        var grant = grants.get(digest);
        if (grant == null) return Optional.empty();
        if (expired(grant, clock.getAsLong())) {
            remove(digest, grant.binding());
            return Optional.empty();
        }
        if (grant.binding().purpose() != purpose) return Optional.empty();
        remove(digest, grant.binding());
        return Optional.of(grant.binding());
    }

    public synchronized void revokeSession(SessionKey session) {
        var peers = bySession.remove(session);
        if (peers != null) peers.values().forEach(digests -> digests.forEach(grants::remove));
    }

    public synchronized void revokePeer(SessionKey session, PeerId peer) {
        var peers = bySession.get(session);
        if (peers == null) return;
        var digests = peers.remove(peer);
        if (digests != null) digests.forEach(grants::remove);
        if (peers.isEmpty()) bySession.remove(session);
    }

    synchronized void expire() {
        expire(clock.getAsLong());
    }

    private void expire(long now) {
        for (int removed = 0; removed < EXPIRATIONS_PER_PASS; removed++) {
            var oldest = grants.firstEntry();
            if (oldest == null || !expired(oldest.getValue(), now)) return;
            remove(oldest.getKey(), oldest.getValue().binding());
        }
    }

    private void remove(String digest, Binding binding) {
        grants.remove(digest);
        var peers = bySession.get(binding.session());
        var digests = peers.get(binding.peerId());
        digests.remove(digest);
        if (digests.isEmpty()) peers.remove(binding.peerId());
        if (peers.isEmpty()) bySession.remove(binding.session());
    }

    private boolean expired(Grant grant, long now) {
        long age = now - grant.issuedAt();
        return age < 0 || age >= ttl;
    }
}
