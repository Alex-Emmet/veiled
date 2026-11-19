package net.methanium.veiled.client.screen.setup.roster;

import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;

import net.methanium.veiled.network.view.gameplay.publicview.RolePublicView;

public final class RolePickerSearch {
    private RolePickerSearch() {}

    public static List<RolePublicView> filter(Collection<RolePublicView> roles, String query,
            Function<RolePublicView, String> translatedName) {
        String normalized = query.strip().toLowerCase(Locale.ROOT);
        return roles.stream()
            .filter(role -> normalized.isEmpty()
                || translatedName.apply(role).toLowerCase(Locale.ROOT).contains(normalized)
                || role.id().toLowerCase(Locale.ROOT).contains(normalized))
            .sorted(Comparator.comparing(translatedName, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(RolePublicView::id))
            .toList();
    }
}
