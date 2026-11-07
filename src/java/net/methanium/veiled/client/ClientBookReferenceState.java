package net.methanium.veiled.client;

import java.util.Optional;
import java.util.UUID;
import net.methanium.veiled.network.payload.documents.BookReferencePayload;

import net.methanium.veiled.network.view.BookReferenceView;
import net.methanium.veiled.network.view.RolePublicView;

public final class ClientBookReferenceState {
    private static BookReferenceView view;
    private static UUID sourceMatchId;
    private static UUID previousMatchId;
    private static BookReferenceView previousMatchView;
    private static net.methanium.veiled.network.view.PublicMatchSettingsView settings;
    private ClientBookReferenceState() {}

    public static BookReferenceView view() { return view; }

    public static BookReferenceView viewForMatch(UUID matchId) {
        UUID expected = matchId == null ? BookReferencePayload.WAITING : matchId;
        if (expected.equals(sourceMatchId)) return view;
        return expected.equals(previousMatchId) ? previousMatchView : null;
    }

    public static boolean update(BookReferencePayload payload) {
        var incoming = payload.view();
        if (payload.settings() != null && !payload.matchId().equals(payload.settings().matchId())) return false;
        if (view != null && incoming.revision() < view.revision()) return false;
        if (view != null && incoming.revision() == view.revision()
                && payload.matchId().equals(sourceMatchId) && incoming.equals(view)) return false;
        if (sourceMatchId != null && !sourceMatchId.equals(BookReferencePayload.WAITING)
                && !sourceMatchId.equals(payload.matchId())) {
            previousMatchId = sourceMatchId;
            previousMatchView = view;
        }
        sourceMatchId = payload.matchId();
        settings = payload.settings();
        view = incoming;
        return true;
    }

    public static Optional<RolePublicView> role(String roleId) {
        return view == null ? Optional.empty() : view.roles().stream().filter(role -> role.id().equals(roleId)).findFirst();
    }

    public static Optional<RolePublicView> role(UUID matchId, String roleId) {
        BookReferenceView reference = viewForMatch(matchId);
        return reference == null ? Optional.empty()
            : reference.roles().stream().filter(role -> role.id().equals(roleId)).findFirst();
    }

    public static void clear() {
        view = null;
        sourceMatchId = null;
        previousMatchId = null;
        previousMatchView = null;
        settings = null;
    }

    public static net.methanium.veiled.network.view.PublicMatchSettingsView settingsForMatch(UUID matchId) {
        return settings != null && settings.matchId().equals(matchId) ? settings : null;
    }
}
