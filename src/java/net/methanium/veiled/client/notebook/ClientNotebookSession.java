package net.methanium.veiled.client.notebook;

import net.methanium.veiled.client.network.ClientParticipantRequests;
import net.methanium.veiled.network.payload.gameplay.feedback.RequestDeferredPayload.Family;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.methanium.veiled.client.screen.notebook.NotebookScreen;
import net.methanium.veiled.client.session.ClientGameState;
import net.methanium.veiled.client.session.ClientRoomSession;
import net.methanium.veiled.network.payload.documents.DocumentViewPayload;
import net.methanium.veiled.network.payload.documents.RequestDocumentPayload;
import net.methanium.veiled.network.payload.documents.EditDocumentPayload;
import net.methanium.veiled.network.payload.documents.TearOutPagePayload;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

public final class ClientNotebookSession {
    private record Key(UUID match, UUID notebook, int page) {}
    private record Pending(Key key, UUID pageId, String savedText, boolean navigation, long generation,
            long revision, int destinationSlot, long sentAtNanos) {}
    public static final class Draft {
        public record ViewState(int cursor, int anchor, double scroll, boolean focused) {}
        public DocumentViewPayload page;
        public String text;
        public ViewState viewState;
        public boolean failed;
        public boolean conflict;
        public DocumentViewPayload latest;
        private Draft(DocumentViewPayload page) { this.page = page; this.text = page.text(); }
        public boolean dirty() { return !text.equals(page.text()); }
    }
    private static final Map<Key, Draft> drafts = new HashMap<>();
    private static final Map<UUID, Pending> pending = new HashMap<>();
    private static ClientRoomSession.Token owner;
    private static UUID openingId, openingNotebook;
    private static Screen openingScreen;
    private static long navigation;
    private static Key tearIntent;
    private static final long OUTCOME_TIMEOUT_NANOS = java.util.concurrent.TimeUnit.SECONDS.toNanos(10);
    private ClientNotebookSession() {}

    public static void opening(UUID requestId, UUID notebook, Screen screen) {
        checkOwner();
        openingId = requestId;
        openingNotebook = notebook;
        openingScreen = screen;
    }

    private static void checkOwner() {
        if (!ClientRoomSession.token().equals(owner)) {
            clear();
            owner = ClientRoomSession.token();
        }
    }

    public static void cancelOpening(Screen screen) {
        if (openingScreen == screen) { openingId = null; openingNotebook = null; openingScreen = null; }
    }

    public static boolean pending(DocumentViewPayload page) {
        Key key = new Key(page.matchId(), page.notebookId(), page.page());
        return pending.values().stream().anyMatch(value -> value.key().equals(key) && !value.navigation());
    }

    public static boolean outcomeUnknown(DocumentViewPayload page) {
        Key key = new Key(page.matchId(), page.notebookId(), page.page());
        return pending.values().stream().anyMatch(value -> value.key().equals(key) && !value.navigation()
            && System.nanoTime() - value.sentAtNanos() >= OUTCOME_TIMEOUT_NANOS);
    }

    public static void retry(DocumentViewPayload page) {
        Key key = new Key(page.matchId(), page.notebookId(), page.page());
        var entry = pending.entrySet().stream().filter(value -> value.getValue().key().equals(key)
            && !value.getValue().navigation()).findFirst().orElse(null);
        if (entry == null || !outcomeUnknown(page)) return;
        var request = entry.getValue();
        pending.put(entry.getKey(), new Pending(key, request.pageId(), request.savedText(), false, request.generation(),
            request.revision(), request.destinationSlot(), System.nanoTime()));
        if (request.savedText() != null) {
            ClientParticipantRequests.send(Family.DOCUMENT_EDIT, key.match(), entry.getKey(), new EditDocumentPayload(key.match(), entry.getKey(), key.notebook(), key.page(),
                request.revision(), request.savedText()));
        } else {
            ClientParticipantRequests.send(Family.DOCUMENT_TEAR, key.match(), entry.getKey(), new TearOutPagePayload(key.match(), entry.getKey(), key.notebook(), key.page(),
                request.destinationSlot(), request.revision()));
        }
    }

    public static void closed(DocumentViewPayload page) {
        Key key = new Key(page.matchId(), page.notebookId(), page.page());
        if (key.equals(tearIntent)) tearIntent = null;
    }

    public static boolean tearing(DocumentViewPayload page) {
        Key key = new Key(page.matchId(), page.notebookId(), page.page());
        return key.equals(tearIntent) || pending.values().stream().anyMatch(value -> value.key().equals(key) && !value.navigation() && value.savedText() == null);
    }

    public static void clear() {
        drafts.clear(); pending.clear(); openingId = null; openingNotebook = null; openingScreen = null;
        tearIntent = null; navigation++;
    }

    public static void read(DocumentViewPayload page, int target) {
        Key current = new Key(page.matchId(), page.notebookId(), page.page());
        if (current.equals(tearIntent) && target != page.page()) tearIntent = null;
        UUID request = UUID.randomUUID();
        Key key = new Key(page.matchId(), page.notebookId(), target);
        pending.put(request, new Pending(key, null, null, true, ++navigation, 0, -1, System.nanoTime()));
        ClientParticipantRequests.send(Family.DOCUMENT_READ, page.matchId(), request, new RequestDocumentPayload(page.matchId(), request, page.notebookId(), target));
    }

    public static void mutation(UUID request, DocumentViewPayload page, String savedText, int destinationSlot) {
        Key key = new Key(page.matchId(), page.notebookId(), page.page());
        Draft draft = drafts.get(key);
        if (draft != null) draft.failed = false;
        pending.put(request, new Pending(key, page.pageId(), savedText, false, navigation, page.revision(), destinationSlot, System.nanoTime()));
    }

    public static void tear(Draft draft) {
        Key key = new Key(draft.page.matchId(), draft.page.notebookId(), draft.page.page());
        tearIntent = key;
        if (!pending(draft.page)) continueTear(Minecraft.getInstance(), key, draft);
    }

    private static void continueTear(Minecraft client, Key key, Draft draft) {
        if (!key.equals(tearIntent) || !(client.gui.screen() instanceof NotebookScreen screen)
                || !screen.showing(key.match(), key.notebook(), key.page()) || client.player == null) {
            tearIntent = null;
            return;
        }
        UUID request = net.methanium.veiled.client.network.ClientItemRequestIds.create();
        if (draft.dirty()) {
            mutation(request, draft.page, draft.text, -1);
            ClientParticipantRequests.send(Family.DOCUMENT_EDIT, key.match(), request, new EditDocumentPayload(key.match(), request, key.notebook(), key.page(),
                draft.page.revision(), draft.text));
            return;
        }
        int slot = -1;
        for (int i = 0; i < 9; i++) if (client.player.getInventory().getItem(i).isEmpty()) { slot = i; break; }
        if (slot < 0) { draft.failed = true; tearIntent = null; return; }
        mutation(request, draft.page, null, slot);
        ClientParticipantRequests.send(Family.DOCUMENT_TEAR, key.match(), request, new TearOutPagePayload(key.match(), request, key.notebook(), key.page(), slot, draft.page.revision()));
    }

    public static void receive(Minecraft client, DocumentViewPayload page) {
        checkOwner();
        var view = ClientGameState.view();
        if (view == null || !view.matchId().equals(page.matchId())) return;
        Key key = new Key(page.matchId(), page.notebookId(), page.page());
        boolean open = page.requestId().equals(openingId) && page.notebookId().equals(openingNotebook)
            && client.gui.screen() == openingScreen;
        Pending request = pending.get(page.requestId());
        if (!open && (request == null || !request.key().equals(key))) return;
        if (request != null && request.key().equals(key)) pending.remove(page.requestId());
        if (open) { openingId = null; openingNotebook = null; openingScreen = null; }
        if (!page.accepted()) {
            Draft failed = drafts.get(key);
            if (failed != null && request != null && !request.navigation()) {
                failed.failed = true;
                if (page.failure() == DocumentViewPayload.Failure.STALE_REVISION) {
                    failed.conflict = true;
                    read(failed.page, failed.page.page());
                }
            }
            if (key.equals(tearIntent)) tearIntent = null;
            return;
        }
        if (request != null && !request.navigation()) {
            pending.entrySet().removeIf(entry -> entry.getValue().navigation() && entry.getValue().key().equals(key));
        }
        Draft draft = drafts.get(key);
        if (draft == null) {
            draft = new Draft(page);
            drafts.put(key, draft);
        } else if (draft.conflict && request != null && request.navigation()) {
            draft.latest = page;
        } else if (request != null && request.savedText() != null) {
            if (!request.pageId().equals(page.pageId())) {
                draft.conflict = true;
                draft.latest = page;
            } else if (draft.page.pageId().equals(page.pageId()) && page.revision() >= draft.page.revision()) {
                if (draft.text.equals(request.savedText())) draft.text = page.text();
                draft.page = page;
            }
        } else if (!draft.dirty() && (draft.page.pageId().equals(page.pageId())
                ? page.revision() >= draft.page.revision() : !page.attached())) {
            draft.page = page;
            draft.text = page.text();
        } else if (request != null && request.navigation() && draft.dirty()
                && (!draft.page.pageId().equals(page.pageId()) || page.revision() > draft.page.revision())) {
            draft.conflict = true;
            draft.latest = page;
        }
        if (request != null && !request.navigation() && key.equals(tearIntent)) {
            if (request.savedText() == null) tearIntent = null;
            else if (draft.conflict) tearIntent = null;
            else continueTear(client, key, draft);
        }
        if (open) client.gui.setScreen(new NotebookScreen(draft));
        else if (client.gui.screen() instanceof NotebookScreen screen
                && screen.showingNotebook(key.match(), key.notebook())
                && (request.navigation() && request.generation() == navigation
                    || !request.navigation() && screen.showing(key.match(), key.notebook(), key.page()))) {
            screen.update(draft);
        }
    }
}
