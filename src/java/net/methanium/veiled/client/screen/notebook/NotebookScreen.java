package net.methanium.veiled.client.screen.notebook;

import net.methanium.veiled.client.network.ClientParticipantRequests;
import net.methanium.veiled.network.payload.gameplay.feedback.RequestDeferredPayload.Family;
import net.methanium.veiled.client.network.ClientItemRequestIds;

import java.util.UUID;
import net.methanium.veiled.client.notebook.ClientNotebookSession;
import net.methanium.veiled.client.notebook.ClientNotebookSession.Draft;
import net.methanium.veiled.client.session.ClientGameState;
import net.methanium.veiled.network.payload.documents.EditDocumentPayload;
import net.methanium.veiled.network.payload.documents.TearOutPagePayload;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.MultiLineEditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class NotebookScreen extends Screen {
    private Draft draft;
    private MultiLineEditBox text;
    private Button previous, next, save, tear;

    public NotebookScreen(Draft draft) {
        super(Component.translatable("screen.veiled.notebook.title"));
        this.draft = draft;
    }

    @Override protected void init() {
        if (text != null) draft.viewState = NotebookTextEditor.capture(text);
        int left = width / 2 - 150;
        int editorHeight = Math.max(40, height - 190);
        text = MultiLineEditBox.builder().setX(left).setY(66)
            .build(font, 300, editorHeight, Component.translatable("screen.veiled.notebook.text"));
        text.setCharacterLimit(4096);
        text.setValue(draft.text);
        text.setValueListener(value -> draft.text = value);
        text.active = draft.page.attached();
        addRenderableWidget(text);
        NotebookTextEditor.restore(text, draft.viewState);
        if (draft.viewState != null && draft.viewState.focused() && text.active) setFocused(text);
        int buttons = 72 + editorHeight;
        previous = addRenderableWidget(Button.builder(Component.translatable("screen.veiled.notebook.previous"), ignored -> request(draft.page.page() - 1))
            .bounds(left, buttons, 96, 20).build());
        next = addRenderableWidget(Button.builder(Component.translatable("screen.veiled.notebook.next"), ignored -> request(draft.page.page() + 1))
            .bounds(left + 204, buttons, 96, 20).build());
        save = addRenderableWidget(Button.builder(Component.translatable("screen.veiled.notebook.save"), ignored -> { if (draft.conflict) resolveConflict(false); else if (ClientNotebookSession.outcomeUnknown(draft.page)) ClientNotebookSession.retry(draft.page); else save(); })
            .bounds(left, buttons + 24, 300, 20).build());
        tear = addRenderableWidget(Button.builder(Component.translatable("screen.veiled.notebook.tear"), ignored -> { if (draft.conflict) resolveConflict(true); else tearOut(); })
            .bounds(left, buttons + 48, 300, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back"), ignored -> onClose())
            .bounds(left, height - 30, 300, 20).build());
        updateAvailability();
    }

    public boolean showingNotebook(UUID match, UUID notebook) {
        return draft.page.matchId().equals(match) && draft.page.notebookId().equals(notebook);
    }

    public Component onboardingTearAction() {
        if (draft.conflict || !draft.page.attached()) return Component.empty();
        return Component.translatable(draft.dirty() ? "onboarding.veiled.notebook.dirty_action"
            : "onboarding.veiled.notebook.clean_action", Component.translatable(draft.dirty()
                ? "screen.veiled.notebook.save_and_tear" : "screen.veiled.notebook.tear"));
    }

    public boolean showing(UUID match, UUID notebook, int page) {
        return draft.page.matchId().equals(match) && draft.page.notebookId().equals(notebook) && draft.page.page() == page;
    }

    public void update(Draft next) {
        boolean switched = draft != next;
        boolean changed = text != null && !text.getValue().equals(next.text);
        if (text != null && (switched || changed))
            draft.viewState = NotebookTextEditor.capture(text);
        draft = next;
        if (text != null) {
            if (switched || changed) {
                text.setValue(draft.text);
                NotebookTextEditor.restore(text, draft.viewState);
                if (draft.viewState == null) text.setScrollAmount(0);
            }
            text.active = draft.page.attached();
            if (switched) {
                if (draft.viewState != null && draft.viewState.focused() && text.active) setFocused(text);
                else setFocused(null);
            }
            updateAvailability();
        }
    }

    private void updateAvailability() {
        boolean space = false;
        if (minecraft.player != null) {
            for (int slot = 0; slot < 9; slot++) {
                if (minecraft.player.getInventory().getItem(slot).isEmpty()) { space = true; break; }
            }
        }
        text.active = draft.page.attached() && !ClientNotebookSession.tearing(draft.page);
        previous.active = draft.page.page() > 0;
        next.active = draft.page.page() < 19;
        save.active = draft.conflict ? draft.latest != null && draft.latest.attached()
            : draft.page.attached() && ClientGameState.view() != null
                && (ClientNotebookSession.outcomeUnknown(draft.page)
                    || draft.dirty() && !ClientNotebookSession.pending(draft.page));
        save.setMessage(Component.translatable(draft.conflict ? "screen.veiled.notebook.keep_draft"
            : ClientNotebookSession.outcomeUnknown(draft.page) ? "screen.veiled.notebook.retry" : "screen.veiled.notebook.save"));
        tear.active = draft.conflict ? draft.latest != null
            : draft.page.attached() && ClientGameState.view() != null && space && !ClientNotebookSession.tearing(draft.page);
        tear.setMessage(Component.translatable(draft.conflict ? "screen.veiled.notebook.use_server"
            : draft.dirty() ? "screen.veiled.notebook.save_and_tear" : "screen.veiled.notebook.tear"));
        tear.setTooltip(draft.page.attached() && !space
            ? net.minecraft.client.gui.components.Tooltip.create(Component.translatable("tooltip.veiled.notebook.hotbar_full")) : null);
    }

    @Override public void tick() { super.tick(); updateAvailability(); }
    private void request(int index) {
        if (index >= 0 && index < 20) ClientNotebookSession.read(draft.page, index);
    }
    private void save() {
        if (ClientGameState.view() == null || !draft.page.attached()) return;
        UUID request = ClientItemRequestIds.create();
        ClientNotebookSession.mutation(request, draft.page, draft.text, -1);
        ClientParticipantRequests.send(Family.DOCUMENT_EDIT, draft.page.matchId(), request, new EditDocumentPayload(draft.page.matchId(), request,
            draft.page.notebookId(), draft.page.page(), draft.page.revision(), draft.text));
    }
    private void resolveConflict(boolean useServer) {
        if (draft.latest == null) return;
        draft.page = draft.latest;
        draft.latest = null;
        draft.conflict = false;
        draft.failed = false;
        if (useServer) { draft.text = draft.page.text(); text.setValue(draft.text); }
        else save();
    }
    private void tearOut() {
        if (draft.page.attached()) ClientNotebookSession.tear(draft);
    }
    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        graphics.fill(0, 0, width, height, 0xD0101518);
        graphics.fill(width / 2 - 170, 24, width / 2 + 170, height - 18, 0xF0E7DDC7);
        graphics.text(font, title, width / 2 - font.width(title) / 2, 37, 0xFF352C20, false);
        graphics.text(font, Component.translatable("screen.veiled.notebook.page", draft.page.page() + 1, 20),
            width / 2 - 150, 52, 0xFF554936, false);
        String status = draft.conflict ? "conflict" : draft.failed ? "failed"
            : ClientNotebookSession.outcomeUnknown(draft.page) ? "unknown" : ClientNotebookSession.pending(draft.page) ? "saving"
            : draft.dirty() ? "unsaved" : "saved";
        Component label = Component.translatable("screen.veiled.notebook.status." + status);
        graphics.text(font, label, width / 2 + 150 - font.width(label), 52, 0xFF554936, false);
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        if (draft.page.attached()) net.methanium.veiled.client.onboarding.OnboardingExposure.notebookVisible(draft.page.matchId());
    }
    @Override public void onClose() { minecraft.gui.setScreen(null); }
    @Override public void removed() {
        ClientNotebookSession.closed(draft.page);
        if (text != null) draft.viewState = NotebookTextEditor.capture(text);
        super.removed();
    }
    @Override public boolean isPauseScreen() { return false; }
}
