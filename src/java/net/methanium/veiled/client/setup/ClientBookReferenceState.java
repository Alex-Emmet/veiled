package net.methanium.veiled.client.setup;

import net.methanium.veiled.client.*;

import java.util.*;
import net.methanium.veiled.network.payload.documents.BookReferencePayload;
import net.methanium.veiled.network.view.gameplay.*;
import net.methanium.veiled.network.view.gameplay.publicview.*;
import net.methanium.veiled.network.view.gameplay.participant.*;
import net.methanium.veiled.network.view.setup.settings.*;
import net.methanium.veiled.network.view.setup.roster.*;
import net.methanium.veiled.network.view.setup.room.*;
import net.methanium.veiled.network.view.cartography.*;
import net.methanium.veiled.network.view.reference.*;
import net.methanium.veiled.network.view.recap.*;

public final class ClientBookReferenceState {
    private static UUID epoch;
    private static Set<ReferenceKey> permitted = Set.of();
    private static ReferenceKey current;
    private static final Map<ReferenceKey, PublicReferenceDocument> documents = new HashMap<>();
    private ClientBookReferenceState() {}

    public static void authorize(RoomView room) {
        if (epoch != null && !epoch.equals(room.roomEpoch())) clear();
        epoch = room.roomEpoch();
        var keys = new HashSet<ReferenceKey>();
        keys.add(new ReferenceKey(epoch, BookReferencePayload.WAITING));
        if (room.matchId() != null) keys.add(new ReferenceKey(epoch, room.matchId()));
        if (room.resultMatchId() != null) keys.add(new ReferenceKey(epoch, room.resultMatchId()));
        permitted = Set.copyOf(keys);
        current = new ReferenceKey(epoch, switch (room.surface()) {
            case ACTIVE_PARTICIPANT, ACTIVE_OBSERVER -> Objects.requireNonNull(room.matchId());
            default -> BookReferencePayload.WAITING;
        });
        documents.keySet().retainAll(permitted);
    }

    public static PublicReferenceDocument documentForMatch(UUID matchId) {
        return epoch == null ? null : documents.get(new ReferenceKey(epoch, matchId == null ? BookReferencePayload.WAITING : matchId));
    }
    public static BookReferenceView view() {
        var document = documents.get(current);
        return document == null ? null : document.content().book();
    }
    public static boolean missingDocuments() { return !documents.keySet().containsAll(permitted); }
    public static BookReferenceView viewForMatch(UUID matchId) {
        var document = documentForMatch(matchId);
        return document == null ? null : document.content().book();
    }
    public static boolean update(BookReferencePayload payload) {
        var incoming = payload.document();
        if (!incoming.key().roomEpoch().equals(epoch) || !permitted.contains(incoming.key())) return false;
        var previous = documents.get(incoming.key());
        if (previous != null && incoming.revision() <= previous.revision()) {
            if (incoming.revision() == previous.revision() && !incoming.equals(previous))
                net.methanium.veiled.Veiled.LOGGER.warn("Conflicting reference revision for {}", incoming.key());
            return false;
        }
        documents.put(incoming.key(), incoming);
        return true;
    }
    public static Optional<RolePublicView> role(String roleId) { return roleIn(view(), roleId); }
    public static Optional<RolePublicView> role(UUID matchId, String roleId) { return roleIn(viewForMatch(matchId), roleId); }
    private static Optional<RolePublicView> roleIn(BookReferenceView book, String id) {
        return book == null ? Optional.empty() : book.roles().stream().filter(role -> role.id().equals(id)).findFirst();
    }
    public static net.methanium.veiled.network.view.reference.PublicMatchSettingsView settingsForMatch(UUID matchId) {
        var document = documentForMatch(matchId);
        return document == null ? null : document.content().settings();
    }
    public static void clear() { epoch = null; current = null; permitted = Set.of(); documents.clear(); }
}
