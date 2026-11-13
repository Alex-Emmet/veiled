package net.methanium.veiled.client.screen;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.client.ClientGameState;
import net.methanium.veiled.network.payload.documents.EditDocumentPayload;
import net.methanium.veiled.network.payload.documents.DocumentViewPayload;
import net.methanium.veiled.network.payload.documents.RequestDocumentPayload;
import net.methanium.veiled.network.payload.documents.TearOutPagePayload;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class NotebookScreen extends Screen {
    private DocumentViewPayload page;
    private EditBox text;
    private Button previous, next, save, tear;

    public NotebookScreen(DocumentViewPayload page) {
        super(Component.translatable("screen.veiled.notebook.title"));
        this.page = page;
    }

    @Override protected void init() {
        int left = width / 2 - 150;
        text = new EditBox(font, left, 66, 300, 20, Component.translatable("screen.veiled.notebook.text"));
        text.setMaxLength(4096);
        text.setValue(page.text());
        text.setEditable(page.attached());
        addRenderableWidget(text);
        previous = addRenderableWidget(Button.builder(Component.translatable("screen.veiled.notebook.previous"), ignored -> request(page.page() - 1))
            .bounds(left, 100, 96, 20).build());
        next = addRenderableWidget(Button.builder(Component.translatable("screen.veiled.notebook.next"), ignored -> request(page.page() + 1))
            .bounds(left + 204, 100, 96, 20).build());
        save = addRenderableWidget(Button.builder(Component.translatable("screen.veiled.notebook.save"), ignored -> save())
            .bounds(left, 130, 300, 20).build());
        tear = addRenderableWidget(Button.builder(Component.translatable("screen.veiled.notebook.tear"), ignored -> tearOut())
            .bounds(left, 160, 300, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back"), ignored -> onClose())
            .bounds(left, height - 30, 300, 20).build());
        updateAvailability();
    }

    public void update(DocumentViewPayload next) {
        if (!page.notebookId().equals(next.notebookId())) return;
        page = next;
        if (text != null) {
            text.setValue(next.text());
            text.setEditable(next.attached());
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
        previous.active = page.page() > 0;
        next.active = page.page() < 19;
        save.active = page.attached() && ClientGameState.view() != null;
        tear.active = save.active && space;
        tear.setTooltip(page.attached() && !space
            ? net.minecraft.client.gui.components.Tooltip.create(Component.translatable("tooltip.veiled.notebook.hotbar_full")) : null);
    }

    @Override public void tick() {
        super.tick();
        updateAvailability();
    }

    private void request(int index) {
        if (index < 0 || index >= 20) return;
        ClientPlayNetworking.send(new RequestDocumentPayload(page.matchId(), page.notebookId(), index));
    }

    private void save() {
        var view = ClientGameState.view();
        if (view == null || !page.attached()) return;
        ClientPlayNetworking.send(new EditDocumentPayload(page.matchId(), java.util.UUID.randomUUID(),
            page.notebookId(), page.page(), page.revision(), text.getValue()));
    }

    private void tearOut() {
        var player = minecraft.player;
        var view = ClientGameState.view();
        if (player == null || view == null || !page.attached()) return;
        int destination = -1;
        for (int slot = 0; slot < 9; slot++) {
            if (player.getInventory().getItem(slot).isEmpty()) { destination = slot; break; }
        }
        if (destination < 0) return;
        ClientPlayNetworking.send(new TearOutPagePayload(page.matchId(), java.util.UUID.randomUUID(), page.notebookId(),
            page.page(), destination, page.revision()));
    }

    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        graphics.fill(0, 0, width, height, 0xD0101518);
        graphics.fill(width / 2 - 170, 24, width / 2 + 170, height - 18, 0xF0E7DDC7);
        graphics.text(font, title, width / 2 - font.width(title) / 2, 37, 0xFF352C20, false);
        graphics.text(font, Component.translatable("screen.veiled.notebook.page", page.page() + 1, 20),
            width / 2 - 150, 52, 0xFF554936, false);
        super.extractRenderState(graphics, mouseX, mouseY, delta);
    }

    @Override public void onClose() { minecraft.gui.setScreen(null); }
    @Override public boolean isPauseScreen() { return false; }
}
