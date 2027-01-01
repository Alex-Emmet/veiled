package net.methanium.veiled.client.screen.setup.room;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import net.methanium.veiled.client.setup.ClientRoomState;
import net.methanium.veiled.network.codec.setup.RoomProtocolLimits;
import net.methanium.veiled.network.view.setup.room.RoomPlayerView;
import net.methanium.veiled.network.view.setup.room.RoomView;
import net.methanium.veiled.server.hosting.HostedAdmissions;

/** Players and join requests in the order they first appeared, so no row moves while the page is open. */
final class RoomPeople {
    static final class Person {
        final UUID id;
        String name;
        RoomPlayerView player;
        UUID request;
        boolean gone, unverified;
        private long joiningUntil, letInAt;

        Person(UUID id) { this.id = id; }
        void letIn() {
            letInAt = System.nanoTime();
            joiningUntil = letInAt + TimeUnit.SECONDS.toNanos(20);
        }
        /** The take-part control replaces Let in, so the second half of a double click must not reach it. */
        boolean justLetIn() { return letInAt != 0 && System.nanoTime() - letInAt < TimeUnit.SECONDS.toNanos(1); }
        boolean joining() { return player == null && request == null && !gone; }
    }

    private static final int PAGES_PER_UPDATE = 3;
    private final List<Person> people = new ArrayList<>();
    private final Set<UUID> present = new HashSet<>();
    private final BitSet loaded = new BitSet();
    private long revision = -1;

    List<Person> all() { return people; }
    int requests() { return (int) people.stream().filter(person -> person.request != null).count(); }

    void update(RoomView room, List<HostedAdmissions.Pending> requests) {
        if (revision != room.roster().revision()) {
            revision = room.roster().revision();
            present.clear();
            loaded.clear();
        }

        int size = RoomProtocolLimits.ROSTER_PAGE_SIZE;
        int pages = RoomProtocolLimits.lastPageOffset(room.roster().size()) / size + 1;
        int asked = 0;
        for (int page = loaded.nextClearBit(0); page < pages && asked < PAGES_PER_UPDATE; page = loaded.nextClearBit(page + 1)) {
            asked++;
            var rows = ClientRoomState.rosterRows(page * size, size);
            if (rows.size() < Math.min(size, room.roster().size() - page * size)) continue;
            loaded.set(page);
            for (var row : rows) show(room, row);
        }
        var own = room.roster().own();
        if (own != null) show(room, own);

        boolean complete = loaded.cardinality() == pages;
        if (complete) for (var person : people) if (person.player != null && !present.contains(person.id)) person.gone = true;

        for (var request : requests) {
            var person = find(request.accountId());
            if (person == null) people.add(person = new Person(request.accountId()));
            person.name = request.name();
            person.request = request.id();
            person.unverified = !request.verified();
            person.player = null;
            person.gone = false;
        }
        for (var person : people) {
            if (person.request != null && requests.stream().noneMatch(request -> request.id().equals(person.request))) {
                person.request = null;
                // A refused member can still hold an offline place, so read the roster again.
                if (System.nanoTime() - person.joiningUntil >= 0) revision = -1;
            }
            if (person.player == null && person.request == null && System.nanoTime() - person.joiningUntil >= 0) person.gone = true;
        }
    }

    private void show(RoomView room, RoomPlayerView row) {
        var person = find(row.playerId());
        if (person == null) {
            person = new Person(row.playerId());
            boolean owner = room.privateRoom().filter(view -> view.owner().equals(row.playerId())).isPresent();
            people.add(owner ? 0 : people.size(), person);
        }
        person.player = row;
        person.name = row.name();
        person.gone = false;
        present.add(person.id);
    }

    private Person find(UUID id) { return people.stream().filter(person -> person.id.equals(id)).findFirst().orElse(null); }

    void forgetGone() { people.removeIf(person -> person.gone); }
}
