package net.methanium.veiled.client.notebook;

import net.methanium.veiled.client.network.ClientParticipantRequests;
import net.methanium.veiled.client.network.ClientItemRequestIds;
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
    private record Pending(Key key, UUID pageId, String savedText, boolean read, long generation,
            long revision, int destinationSlot, long sentAtNanos) {}
    private static final long NO_NAVIGATION = -1;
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
        return pending.values().stream().anyMatch(value -> value.key().equals(key) && !value.read());
    }

    public static boolean outcomeUnknown(DocumentViewPayload page) {
        Key key = new Key(page.matchId(), page.notebookId(), page.page());
        return pending.values().stream().anyMatch(value -> value.key().equals(key) && !value.read()
            && System.nanoTime() - value.sentAtNanos() >= OUTCOME_TIMEOUT_NANOS);
    }

    public static void retry(DocumentViewPayload page) {
        Key key = new Key(page.matchId(), page.notebookId(), page.page());
        var entry = pending.entrySet().stream().filter(value -> value.getValue().key().equals(key)
            && !value.getValue().read()).findFirst().orElse(null);
        if (entry == null || !outcomeUnknown(page)) return;
        var request = entry.getValue();
        boolean edit = request.savedText() != null;
        var payload = edit
            ? new EditDocumentPayload(key.match(), entry.getKey(), key.notebook(), key.page(),
                request.revision(), request.savedText())
            : new TearOutPagePayload(key.match(), entry.getKey(), key.notebook(), key.page(),
                request.destinationSlot(), request.revision());
        if (ClientParticipantRequests.send(edit ? Family.DOCUMENT_EDIT : Family.DOCUMENT_TEAR,
                key.match(), entry.getKey(), payload).submitted()) {
            entry.setValue(new Pending(key, request.pageId(), request.savedText(), false, request.generation(),
                request.revision(), request.destinationSlot(), System.nanoTime()));
        }
    }

    public static void closed(DocumentViewPayload page) {
        Key key = new Key(page.matchId(), page.notebookId(), page.page());
        if (key.equals(tearIntent)) tearIntent = null;
        navigation++;
    }

    public static boolean tearing(DocumentViewPayload page) {
        Key key = new Key(page.matchId(), page.notebookId(), page.page());
        return key.equals(tearIntent) || pending.values().stream().anyMatch(value -> value.key().equals(key) && !value.read() && value.savedText() == null);
    }

    public static void clear() {
        drafts.clear(); pending.clear(); openingId = null; openingNotebook = null; openingScreen = null;
        tearIntent = null; navigation++;
    }

    public static void read(DocumentViewPayload page, int target) {
        Key current = new Key(page.matchId(), page.notebookId(), page.page());
        if (current.equals(tearIntent) && target != page.page()) tearIntent = null;
        requestPage(new Key(page.matchId(), page.notebookId(), target), ++navigation);
    }

    private static void requestPage(Key key, long generation) {
        UUID request = UUID.randomUUID();
        var submission = ClientParticipantRequests.send(Family.DOCUMENT_READ, key.match(), request,
            new RequestDocumentPayload(key.match(), request, key.notebook(), key.page()), () -> pending.remove(request));
        if (submission.submitted())
            pending.put(request, new Pending(key, null, null, true, generation, 0, -1, System.nanoTime()));
    }

    public static void save(Draft draft) {
        var view = ClientGameState.view();
        if (view == null || !view.matchId().equals(draft.page.matchId()) || !ClientRoomSession.token().equals(owner)
                || !draft.page.attached() || draft.conflict || !draft.dirty() || pending(draft.page)) return;
        submitMutation(draft, draft.text, -1);
    }

    private static void submitMutation(Draft draft, String savedText, int destinationSlot) {
        var page = draft.page;
        var request = ClientItemRequestIds.create();
        boolean edit = savedText != null;
        var payload = edit
            ? new EditDocumentPayload(page.matchId(), request, page.notebookId(), page.page(), page.revision(), savedText)
            : new TearOutPagePayload(page.matchId(), request, page.notebookId(), page.page(), destinationSlot, page.revision());
        var submission = ClientParticipantRequests.send(edit ? Family.DOCUMENT_EDIT : Family.DOCUMENT_TEAR,
            page.matchId(), request, payload);
        draft.failed = !submission.submitted();
        if (draft.failed) {
            tearIntent = null;
            return;
        }

        Key key = new Key(page.matchId(), page.notebookId(), page.page());
        pending.put(request, new Pending(key, page.pageId(), savedText, false, navigation, page.revision(),
            destinationSlot, System.nanoTime()));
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
        if (draft.dirty()) {
            save(draft);
            return;
        }
        int slot = -1;
        for (int i = 0; i < 9; i++) if (client.player.getInventory().getItem(i).isEmpty()) { slot = i; break; }
        if (slot < 0) { draft.failed = true; tearIntent = null; return; }
        submitMutation(draft, null, slot);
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
            if (failed != null && request != null && !request.read()) {
                failed.failed = true;
                if (page.failure() == DocumentViewPayload.Failure.STALE_REVISION) {
                    failed.conflict = true;
                    requestPage(key, NO_NAVIGATION);
                }
            }
            if (key.equals(tearIntent)) tearIntent = null;
            return;
        }
        if (request != null && !request.read()) {
            pending.values().removeIf(value -> value.read() && value.key().equals(key)
                && value.generation() <= request.generation());
        }
        Draft draft = drafts.get(key);
        if (draft == null) {
            draft = new Draft(page);
            drafts.put(key, draft);
        } else if (draft.conflict && (open || request.read())) {
            draft.latest = page;
        } else if (request != null && request.savedText() != null) {
            if (!request.pageId().equals(page.pageId())) {
                draft.conflict = true;
                draft.latest = page;
            } else if (draft.page.pageId().equals(page.pageId()) && page.revision() >= draft.page.revision()) {
                if (draft.text.equals(request.savedText())) draft.text = page.text();
                draft.page = page;
            }
        } else if (!pending(page)) {
            boolean samePage = draft.page.pageId().equals(page.pageId());
            if (!draft.dirty() && (samePage ? page.revision() >= draft.page.revision() : !page.attached())) {
                draft.page = page;
                draft.text = page.text();
            } else if (draft.dirty() && (!samePage || page.revision() > draft.page.revision())) {
                draft.conflict = true;
                draft.latest = page;
            }
        }
        if (request != null && !request.read() && key.equals(tearIntent)) {
            if (request.savedText() == null) tearIntent = null;
            else if (draft.conflict) tearIntent = null;
            else continueTear(client, key, draft);
        }
        // Edits made during a save can outlive the screen or the current page.
        if (request != null && request.savedText() != null && !draft.failed && !key.equals(tearIntent)
                && (!(client.gui.screen() instanceof NotebookScreen current)
                    || !current.showing(key.match(), key.notebook(), key.page()))) save(draft);
        if (open) client.gui.setScreen(new NotebookScreen(draft));
        else if (client.gui.screen() instanceof NotebookScreen screen
                && screen.showingNotebook(key.match(), key.notebook())
                && (request.read() && request.generation() == navigation
                    || (!request.read() || request.generation() == NO_NAVIGATION)
                        && screen.showing(key.match(), key.notebook(), key.page()))) {
            screen.update(draft);
        }
    }
}
