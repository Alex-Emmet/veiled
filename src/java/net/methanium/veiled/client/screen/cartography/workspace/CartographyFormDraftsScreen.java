package net.methanium.veiled.client.screen.cartography.workspace;

import net.methanium.veiled.client.screen.*;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

final class CartographyFormDraftsScreen extends Screen {
    private final Screen parent;
    private final CartographyEditorForms forms;
    private final Function<CartographyEditorForms.FormKey, String> label;
    private final Consumer<CartographyEditorForms.FormKey> returnTo;
    private int page;

    private int pageSize() {
        int contentTop = 36;
        int footerTop = height - 36;
        int rowHeight = 44;
        return Math.max(1, (footerTop - contentTop) / rowHeight);
    }

    CartographyFormDraftsScreen(Screen parent, CartographyEditorForms forms,
            Function<CartographyEditorForms.FormKey, String> label,
            Consumer<CartographyEditorForms.FormKey> returnTo) {
        super(Component.translatable("screen.veiled.cartography.local_drafts"));
        this.parent = parent;
        this.forms = forms;
        this.label = label;
        this.returnTo = returnTo;
    }

    @Override protected void init() {
        List<CartographyEditorForms.FormKey> keys = forms.dirtyKeys();
        int capacity = pageSize();
        int pages = Math.max(1, (keys.size() + capacity - 1) / capacity);
        page = Math.clamp(page, 0, pages - 1);
        int start = page * capacity;
        int end = Math.min(keys.size(), start + capacity);
        int y = 36;
        for (CartographyEditorForms.FormKey key : keys.subList(start, end)) {
            CartographyEditorForms.FormDraft draft = forms.draft(key);
            String status = draft.pending() ? "screen.veiled.cartography.pending_apply"
                : draft.conflicted() || draft.objectMissing() ? "screen.veiled.cartography.form_conflict"
                : "screen.veiled.cartography.local_input";
            addRenderableWidget(Button.builder(Component.literal(label.apply(key)), ignored -> returnTo.accept(key))
                .bounds(12, y, width - 176, 20).build());
            addRenderableWidget(Button.builder(Component.translatable(status), ignored -> {})
                .bounds(width - 158, y, 146, 20).build()).active = false;
            if (!draft.pending()) addRenderableWidget(Button.builder(
                Component.translatable("screen.veiled.cartography.discard_draft"), ignored -> confirmDiscard(key))
                .bounds(12, y + 22, width - 24, 18).build());
            y += 44;
        }
        addRenderableWidget(Button.builder(Component.translatable("gui.back"), ignored -> minecraft.gui.setScreen(parent))
            .bounds(12, height - 28, 72, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.previous_page"), ignored -> {
            page--;
            rebuildWidgets();
        }).bounds(width - 154, height - 28, 68, 20).build()).active = page > 0;
        addRenderableWidget(Button.builder(Component.translatable("gui.next_page"), ignored -> {
            page++;
            rebuildWidgets();
        }).bounds(width - 80, height - 28, 68, 20).build()).active = (page + 1) * capacity < keys.size();
    }

    private void confirmDiscard(CartographyEditorForms.FormKey key) {
        minecraft.gui.setScreen(new ConfirmScreen(confirmed -> {
            if (confirmed) forms.discard(key);
            minecraft.gui.setScreen(this);
        }, Component.translatable("screen.veiled.cartography.local_drafts"),
            Component.translatable("screen.veiled.cartography.discard_draft_confirm")) {
            @Override public boolean isPauseScreen() { return false; }
        });
    }

    @Override public boolean isPauseScreen() { return false; }
}
