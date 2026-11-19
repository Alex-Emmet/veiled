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
    public record Binding(SessionKey session, long controllerEpoch, PeerId peerId, TicketPurpose purpose) {
        public Binding {
            Objects.requireNonNull(session);
            Objects.requireNonNull(peerId);
            Objects.requireNonNull(purpose);
            if (controllerEpoch < 0) throw new IllegalArgumentException("Invalid epoch");
        }
    }
    private record Grant(Binding binding, long issuedAt) {}
    private final Map<String, Grant> grants = new HashMap<>();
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
        grants.values().removeIf(grant -> expired(grant, now));
        if (grants.size() >= maximum) throw new IllegalStateException("Ticket capacity reached");
        for (int attempt = 0; attempt < 32; attempt++) {
            var token = SecretToken.generate(random);
            if (grants.putIfAbsent(token.digest(), new Grant(binding, now)) == null) return token;
        }
        throw new IllegalStateException("Could not allocate capability");
    }

    public synchronized Optional<Binding> consume(SecretToken token, TicketPurpose purpose) {
        Objects.requireNonNull(purpose);
        var grant = grants.get(token.digest());
        if (grant == null) return Optional.empty();
        if (expired(grant, clock.getAsLong())) {
            grants.remove(token.digest());
            return Optional.empty();
        }
        if (grant.binding().purpose() != purpose) return Optional.empty();
        grants.remove(token.digest());
        return Optional.of(grant.binding());
    }

    public synchronized void revokeSession(SessionKey session) {
        grants.values().removeIf(grant -> grant.binding().session().equals(session));
    }
    public synchronized void revokePeer(SessionKey session,PeerId peer) {
        grants.values().removeIf(grant -> grant.binding().session().equals(session) && grant.binding().peerId().equals(peer));
    }

    private boolean expired(Grant grant, long now) {
        long age = now - grant.issuedAt();
        return age < 0 || age >= ttl;
    }
}
