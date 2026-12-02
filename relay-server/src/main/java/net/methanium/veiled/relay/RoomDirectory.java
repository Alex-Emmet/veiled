package net.methanium.veiled.relay;

import net.methanium.veiled.hosting.protocol.admission.JoinReadiness;
import net.methanium.veiled.hosting.protocol.admission.JoinRoute;
import net.methanium.veiled.hosting.protocol.session.Compatibility;
import net.methanium.veiled.hosting.protocol.session.HostedSessionId;
import net.methanium.veiled.hosting.protocol.session.JoinCode;
import net.methanium.veiled.hosting.protocol.session.SessionDescriptor;
import net.methanium.veiled.hosting.protocol.session.SessionKey;

import java.security.SecureRandom;
import java.time.*;
import java.util.*;
import java.util.function.LongSupplier;
import net.methanium.veiled.hosting.protocol.*;

/** All directory transactions use this monitor; no method performs network or disk I/O. */
public final class RoomDirectory {
    private static final int EXPIRATIONS_PER_PASS = 64;

    public static final class Unavailable extends IllegalStateException {
        Unavailable(String message) { super(message); }
    }
    public record Reservation(SessionKey key, JoinCode code) {
        @Override public String toString() { return "Reservation[" + key + "]"; }
    }
    private static final class Room {
        final SessionKey key;
        JoinCode code;
        final Object owner;
        final Compatibility compatibility;
        final String name;
        String map;
        String digest;
        long selectionRevision=-1;
        long renewed;
        JoinReadiness readiness;
        boolean accepting;
        Room(SessionKey key, JoinCode code, Object owner, Compatibility compatibility, String name, String map, String digest, long now) {
            this.key = key; this.code = code; this.owner = owner; this.compatibility = compatibility;
            this.name = name; this.map = map; this.renewed = now;
            this.digest = digest;
            readiness = new JoinReadiness(false, false, false, false, false, false, false);
        }
    }
    private final LinkedHashMap<SessionKey, Room> rooms = new LinkedHashMap<>();
    private final Map<JoinCode, Room> codes = new HashMap<>();
    private final IdentityHashMap<Object, Room> owners = new IdentityHashMap<>();
    private final SecureRandom random;
    private final LongSupplier clock;
    private final long lease;
    private final int maximumRooms;
    private final int allocationAttempts;
    private final TicketBook tickets;

    public RoomDirectory(SecureRandom random, LongSupplier clock, Duration lease, int maximumRooms,
            int allocationAttempts, TicketBook tickets) {
        this.random = Objects.requireNonNull(random);
        this.clock = Objects.requireNonNull(clock);
        this.lease = lease.toNanos();
        this.tickets = Objects.requireNonNull(tickets);
        if (this.lease <= 0 || maximumRooms <= 0 || maximumRooms > 1_048_576 || allocationAttempts <= 0) throw new IllegalArgumentException("Invalid room limits");
        this.maximumRooms = maximumRooms;
        this.allocationAttempts = allocationAttempts;
    }

    public synchronized Reservation reserve(Object authenticatedControl, Compatibility compatibility, String name, String map) {
        return reserve(authenticatedControl, new SessionKey(new HostedSessionId(UUID.randomUUID()), 0), compatibility, name, map);
    }

    public synchronized Reservation reserve(Object authenticatedControl, SessionKey key, Compatibility compatibility, String name, String map) {
        return reserve(authenticatedControl,key,compatibility,name,map,"0".repeat(64));
    }

    public synchronized Reservation reserve(Object authenticatedControl, SessionKey key, Compatibility compatibility, String name, String map, String digest) {
        Objects.requireNonNull(authenticatedControl);
        Objects.requireNonNull(compatibility);
        // Reuse the public metadata validation before retaining any untrusted strings.
        new SessionDescriptor(key, name, compatibility, new JoinReadiness(false, false, false, false, false, false, false), map, digest, false, Instant.now());
        long now = clock.getAsLong();
        expire(now);
        Room previous = owners.get(authenticatedControl);
        if (previous != null && expired(previous, now)) remove(previous);
        previous = rooms.get(key);
        if (previous != null && expired(previous, now)) remove(previous);
        if (owners.containsKey(authenticatedControl) || rooms.containsKey(key)) throw new IllegalStateException("Control or session already owns a room");
        if (rooms.size() >= maximumRooms) throw new Unavailable("Room capacity reached");
        JoinCode code = allocateCode(now);
        Room room = new Room(key, code, authenticatedControl, compatibility, name, map, digest, now);
        rooms.put(key, room);
        codes.put(code, room);
        owners.put(authenticatedControl, room);
        return new Reservation(key, code);
    }

    public synchronized JoinCode regenerate(Object control, SessionKey key) {
        long now = clock.getAsLong();
        Room room = rooms.get(key);
        if (room == null || room.owner != control || expired(room, now)) throw new Unavailable("Room is unavailable");
        JoinCode code = allocateCode(now);
        codes.remove(room.code,room); room.code = code; codes.put(code,room);
        return code;
    }

    private JoinCode allocateCode(long now) {
        for (int attempt = 0; attempt < allocationAttempts; attempt++) {
            JoinCode code = JoinCode.generate(random);
            Room previous = codes.get(code);
            if (previous != null) {
                if (!expired(previous, now)) continue;
                remove(previous);
            }
            return code;
        }
        throw new Unavailable("Code allocation retry required");
    }

    public synchronized boolean live(SessionKey key) { Room room = rooms.get(key); return room != null && !expired(room, clock.getAsLong()); }
    public synchronized long updateMap(Object control,SessionKey key,long revision,String map,String digest) {
        Room room=rooms.get(key);
        if(room==null || room.owner!=control || expired(room, clock.getAsLong()))throw new Unavailable("Room is unavailable");
        new SessionDescriptor(key,room.name,room.compatibility,room.readiness,map,digest,room.accepting,Instant.now());
        if(revision<0)throw new IllegalArgumentException("Invalid selection revision");
        if(revision<room.selectionRevision)return room.selectionRevision;
        if(revision==room.selectionRevision) {
            if(!room.map.equals(map) || !room.digest.equals(digest))throw new IllegalArgumentException("Conflicting selection revision");
            return revision;
        }
        room.map=map;room.digest=digest;room.selectionRevision=revision;return revision;
    }

    public synchronized boolean heartbeat(Object control, SessionKey key, JoinReadiness readiness, boolean accepting) {
        Objects.requireNonNull(readiness);
        long now = clock.getAsLong();
        Room room = rooms.get(key);
        if (room == null || room.owner != control || expired(room, now)) return false;
        room.renewed = now;
        room.readiness = readiness;
        room.accepting = accepting;
        rooms.putLast(key, room);
        return true;
    }

    public synchronized Optional<SessionDescriptor> lookup(JoinCode code) {
        Room room = codes.get(code);
        if (room == null) return Optional.empty();
        long now = clock.getAsLong();
        if (expired(room, now)) {
            remove(room);
            return Optional.empty();
        }
        long remaining = lease - (now - room.renewed);
        return Optional.of(new SessionDescriptor(room.key, room.name, room.compatibility, room.readiness, room.map,
            room.digest, room.accepting && room.readiness.readyFor(JoinRoute.RELAY), Instant.now().plusNanos(remaining)));
    }

    public synchronized boolean accepts(JoinCode code, SessionKey expected, Compatibility compatibility) {
        Room room = codes.get(code);
        return room != null && room.key.equals(expected) && !expired(room, clock.getAsLong()) && room.accepting
            && room.readiness.readyFor(JoinRoute.RELAY) && room.compatibility.accepts(compatibility, JoinRoute.RELAY);
    }

    public synchronized boolean close(Object control, SessionKey key) {
        Room room = rooms.get(key);
        if (room == null || room.owner != control) return false;
        remove(room);
        return true;
    }

    public synchronized void controlLost(Object control) {
        Room room = owners.get(control);
        if (room != null) remove(room);
    }

    public synchronized void expire() {
        expire(clock.getAsLong());
    }

    private void expire(long now) {
        for (int removed = 0; removed < EXPIRATIONS_PER_PASS; removed++) {
            var oldest = rooms.firstEntry();
            if (oldest == null || !expired(oldest.getValue(), now)) return;
            remove(oldest.getValue());
        }
    }

    private boolean expired(Room room, long now) {
        long elapsed = now - room.renewed;
        return elapsed < 0 || elapsed >= lease;
    }

    private void remove(Room room) {
        rooms.remove(room.key, room);
        codes.remove(room.code, room);
        owners.remove(room.owner, room);
        tickets.revokeSession(room.key);
    }
}
