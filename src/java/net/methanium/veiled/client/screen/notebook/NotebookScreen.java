package net.methanium.veiled.client.screen.notebook;

import java.util.UUID;
import net.methanium.veiled.client.notebook.ClientNotebookSession.Draft;
import net.methanium.veiled.client.notebook.ClientNotebookSession;
import net.methanium.veiled.client.screen.book.render.RoleBookRenderer;
import net.methanium.veiled.client.screen.setup.room.BookUi;
import net.methanium.veiled.client.screen.widgets.UiRect;
import net.methanium.veiled.client.session.ClientGameState;
import net.methanium.veiled.item.VeiledItems;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.ImageButton;
import net.minecraft.client.gui.components.MultiLineEditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.components.WidgetSprites;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

public final class NotebookScreen extends Screen {
    private Draft draft;
    private MultiLineEditBox text;
    private final RoleBookRenderer paper = new RoleBookRenderer();
    private Button previous, next, retry, tear;
    private UiRect book;
    private int saveDelay;

    public NotebookScreen(Draft draft) {
        super(Component.translatable("screen.veiled.notebook.title"));
        this.draft = draft;
    }

    @Override protected void init() {
        if (text != null) draft.viewState = NotebookTextEditor.capture(text);
        int left = (width - 302) / 2;
        int top = Math.max(12, (height - 300) / 2);
        book = new UiRect(left, top, left + 302, height - top);
        int footer = book.bottom() - 34;
        text = MultiLineEditBox.builder().setX(left + 34).setY(top + 15)
            .setShowBackground(false).setShowDecorations(false).setTextShadow(false)
            .setTextColor(BookUi.INK).setCursorColor(BookUi.INK)
            .build(font, 250, footer - top - 20, Component.translatable("screen.veiled.notebook.text"));
        text.setCharacterLimit(4096);
        text.setValue(draft.text);
        text.setValueListener(value -> {
            draft.text = value;
            saveDelay = 10;
        });
        addRenderableWidget(text);
        NotebookTextEditor.restore(text, draft.viewState);
        previous = pageButton(left + 20, footer, -1);
        next = pageButton(left + 97, footer, 1);
        retry = addRenderableWidget(Button.builder(Component.empty(), ignored -> {
            if (draft.conflict) resolveConflict(false);
            else if (ClientNotebookSession.outcomeUnknown(draft.page)) ClientNotebookSession.retry(draft.page);
            else ClientNotebookSession.save(draft);
        }).bounds(left + 18, footer - 2, 124, 20).build());
        tear = addRenderableWidget(new Button(left + 170, footer - 2, 112, 20,
                Component.translatable("screen.veiled.notebook.tear"), ignored -> {
                    if (draft.conflict) resolveConflict(true);
                    else ClientNotebookSession.tear(draft);
                }, narration -> narration.get()) {
            @Override public void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
                int x = getX() + getWidth() - font.width(getMessage());
                if (active && isHoveredOrFocused()) graphics.fill(x - 20, getY(), getX() + getWidth() + 2, getY() + 20, BookUi.MARK);
                if (!draft.conflict) graphics.item(new ItemStack(VeiledItems.TORN_PAGE), x - 19, getY() + 2);
                graphics.text(font, getMessage(), x, getY() + 6, active ? BookUi.RED : BookUi.FADE, false);
            }
        });
        updateAvailability();
        if (text.active && (draft.viewState == null || draft.viewState.focused())) setFocused(text);
    }

    private Button pageButton(int x, int y, int step) {
        String sprite = step < 0 ? "previous_page" : "next_page";
        var label = Component.translatable(step < 0 ? "screen.veiled.notebook.previous" : "screen.veiled.notebook.next");
        return addRenderableWidget(new ImageButton(x, y, 16, 16,
            new WidgetSprites(Identifier.fromNamespaceAndPath("veiled", "ui/" + sprite)), ignored -> {
                flush();
                ClientNotebookSession.read(draft.page, draft.page.page() + step);
            }, label));
    }

    public boolean showingNotebook(UUID match, UUID notebook) {
        return draft.page.matchId().equals(match) && draft.page.notebookId().equals(notebook);
    }

    public Component onboardingTearAction() {
        if (draft.conflict || !draft.page.attached()) return Component.empty();
        return Component.translatable(draft.dirty() ? "onboarding.veiled.notebook.dirty_action"
            : "onboarding.veiled.notebook.clean_action", Component.translatable("screen.veiled.notebook.tear"));
    }

    public boolean showing(UUID match, UUID notebook, int page) {
        return draft.page.matchId().equals(match) && draft.page.notebookId().equals(notebook) && draft.page.page() == page;
    }

    public void update(Draft next) {
        boolean switched = draft != next;
        boolean changed = text != null && !text.getValue().equals(next.text);
        if (text != null && (switched || changed))
            draft.viewState = NotebookTextEditor.capture(text);
        if (switched) {
            flush();
            saveDelay = 0;
        }
        draft = next;
        if (text != null) {
            if (switched || changed) {
                text.setValue(draft.text);
                NotebookTextEditor.restore(text, draft.viewState);
                if (draft.viewState == null) text.setScrollAmount(0);
            }
            text.active = draft.page.attached();
            if (switched) {
                if (text.active && (draft.viewState == null || draft.viewState.focused())) setFocused(text);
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
        boolean unknown = ClientNotebookSession.outcomeUnknown(draft.page);
        boolean problem = draft.conflict || unknown || draft.failed;
        previous.visible = !problem && draft.page.page() > 0;
        next.visible = !problem && draft.page.page() < 19;
        retry.visible = problem;
        retry.active = draft.conflict ? draft.latest != null && draft.latest.attached() : unknown || draft.dirty();
        text.setHeight(book.height() - 54 - (problem ? 14 : 0));
        retry.setMessage(Component.translatable(draft.conflict ? "screen.veiled.notebook.keep_draft" : "screen.veiled.notebook.retry"));
        tear.visible = !unknown && draft.page.attached();
        tear.active = draft.conflict ? draft.latest != null
            : text.active && ClientGameState.view() != null && space;
        tear.setMessage(Component.translatable(draft.conflict ? "screen.veiled.notebook.use_server" : "screen.veiled.notebook.tear"));
        tear.setWidth(font.width(tear.getMessage()) + (draft.conflict ? 0 : 20));
        tear.setX(book.right() - 20 - tear.getWidth());
        tear.setTooltip(!draft.conflict && !space
            ? Tooltip.create(Component.translatable("tooltip.veiled.notebook.hotbar_full")) : null);
    }

    @Override public void tick() {
        super.tick();
        if (saveDelay > 0) saveDelay--;
        if (saveDelay == 0) flush();
        updateAvailability();
    }

    private void flush() {
        if (draft.dirty() && !draft.failed) ClientNotebookSession.save(draft);
    }

    private void resolveConflict(boolean useServer) {
        if (draft.latest == null) return;
        draft.page = draft.latest;
        draft.latest = null;
        draft.conflict = false;
        draft.failed = false;
        if (useServer) { draft.text = draft.page.text(); text.setValue(draft.text); }
        else ClientNotebookSession.save(draft);
    }
    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        graphics.fill(0, 0, width, height, 0x90101518);
        paper.extractNotebook(graphics, book);
        int left = book.left();
        int bottom = text.getBottom();
        int start = text.getY() + 4 + font.lineHeight - (int) text.scrollAmount() % font.lineHeight;
        for (int y = start; y < bottom; y += font.lineHeight)
            graphics.fill(left + 23, y, left + 279, y + 1, 0xFFE7D8BA);
        graphics.fill(left + 31, text.getY(), left + 32, bottom, 0xFFD7AD91);
        if (retry.visible) {
            String status = draft.conflict ? "conflict" : draft.failed ? "failed" : "unknown";
            var message = Component.translatable("screen.veiled.notebook.status." + status);
            graphics.text(font, message, left + 19, bottom + 2, BookUi.RED, false);
        } else {
            var number = Component.translatable("screen.veiled.notebook.page", draft.page.page() + 1, 20);
            graphics.text(font, number, left + 66 - font.width(number) / 2, book.bottom() - 30, BookUi.FADE, false);
        }
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        if (draft.page.attached()) net.methanium.veiled.client.onboarding.OnboardingExposure.notebookVisible(draft.page.matchId());
    }
    @Override public void onClose() { minecraft.gui.setScreen(null); }
    @Override public void removed() {
        flush();
        ClientNotebookSession.closed(draft.page);
        if (text != null) draft.viewState = NotebookTextEditor.capture(text);
        super.removed();
    }
    @Override public boolean isPauseScreen() { return false; }
}
