package net.methanium.veiled.client;

import java.util.Optional;

import net.methanium.veiled.network.view.BookReferenceView;
import net.methanium.veiled.network.view.RolePublicView;

public final class ClientBookReferenceState {
    private static BookReferenceView view;
    private ClientBookReferenceState() {}

    public static BookReferenceView view() { return view; }

    public static boolean update(BookReferenceView incoming) {
        if (view != null && incoming.revision() < view.revision()) return false;
        view = incoming;
        return true;
    }

    public static Optional<RolePublicView> role(String roleId) {
        return view == null ? Optional.empty() : view.roles().stream().filter(role -> role.id().equals(roleId)).findFirst();
    }

    public static void clear() { view = null; }
}
