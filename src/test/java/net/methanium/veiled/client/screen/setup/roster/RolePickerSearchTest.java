package net.methanium.veiled.client.screen.setup.roster;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.network.view.gameplay.publicview.RolePublicView;

final class RolePickerSearchTest {
    private static final List<RolePublicView> ROLES = List.of(
        role("imp", "Imp"), role("monk", "Monk"), role("hitman", "Contract Killer"));

    @Test
    void searchesTranslatedNamesCaseInsensitively() {
        assertEquals(List.of("hitman"), RolePickerSearch.filter(ROLES, "CONTRACT", RolePublicView::name)
            .stream().map(RolePublicView::id).toList());
    }

    @Test
    void searchesRoleIds() {
        assertEquals(List.of("imp"), RolePickerSearch.filter(ROLES, "IM", RolePublicView::name)
            .stream().map(RolePublicView::id).toList());
    }

    @Test
    void emptyQueryReturnsAlphabeticalNames() {
        assertEquals(List.of("hitman", "imp", "monk"), RolePickerSearch.filter(ROLES, "  ", RolePublicView::name)
            .stream().map(RolePublicView::id).toList());
    }

    private static RolePublicView role(String id, String name) {
        return new RolePublicView(id, name, "", "", "", "GOOD", "VILLAGER", 0, 0, 0);
    }
}
