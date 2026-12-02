package net.methanium.veiled.client.screen.book.workspace;

import java.util.List;
import net.methanium.veiled.client.presentation.VeiledRoleText;
import net.methanium.veiled.client.screen.book.BookWorkspaceToken;
import net.methanium.veiled.network.view.reference.BookReferenceView;

final class BookNavigationController {
    final BookWorkspaceToken workspaceToken = new BookWorkspaceToken();
    RoleBookSection chapter = RoleBookSection.TERMINOLOGY;
    String selectedRoleId;
    int roleListPage;
    int detailPage;

    void restore(ClientLetterPresentationStore.BookPosition position) {
        if (position == null) return;
        chapter = position.chapter();
        selectedRoleId = position.roleId();
        roleListPage = position.roleListPage();
        detailPage = position.detailPage();
    }

    ClientLetterPresentationStore.BookPosition snapshot() {
        return new ClientLetterPresentationStore.BookPosition(chapter, selectedRoleId, roleListPage, detailPage);
    }

    RoleBookSection.Entry selectedRole(BookReferenceView view) {
        return chapter.entries(view).stream().filter(role -> role.id().equals(selectedRoleId)).findFirst().orElse(null);
    }

    void ensureSelection(BookReferenceView view) {
        if (selectedRole(view) != null) return;
        selectedRoleId = chapter.entries(view).getFirst().id();
        roleListPage = 0;
        detailPage = 0;
    }

    boolean selectChapter(RoleBookSection next) {
        if (chapter == next) return false;
        chapter = next;
        selectedRoleId = null;
        roleListPage = 0;
        detailPage = 0;
        return true;
    }

    boolean selectRole(String roleId) {
        if (roleId.equals(selectedRoleId)) return false;
        setSelection(roleId);
        return true;
    }

    boolean openRole(BookReferenceView reference, String roleId) {
        var role = reference.roles().stream().filter(candidate -> candidate.id().equals(roleId)).findFirst().orElse(null);
        if (role == null && !roleId.startsWith("term:")) return false;
        chapter = role == null ? RoleBookSection.TERMINOLOGY : RoleBookSection.valueOf(VeiledRoleText.displayArchetype(role));
        setSelection(roleId);
        return true;
    }

    void followSelection(List<List<RoleBookSection.Entry>> pages) {
        for (int page = 0; page < pages.size(); page++) {
            if (pages.get(page).stream().anyMatch(entry -> entry.id().equals(selectedRoleId))) {
                roleListPage = page;
                return;
            }
        }
    }

    void clampPage(boolean detail, int count) {
        int last = Math.max(0, count - 1);
        if (detail) detailPage = Math.clamp(detailPage, 0, last);
        else roleListPage = Math.clamp(roleListPage, 0, last);
    }

    void turnPage(boolean detail, boolean next) {
        int step = next ? 1 : -1;
        if (detail) detailPage += step;
        else roleListPage += step;
    }

    private void setSelection(String roleId) {
        selectedRoleId = roleId;
        detailPage = 0;
    }
}
