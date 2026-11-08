package net.methanium.veiled.client.screen;

import net.methanium.veiled.network.payload.setup.SetupPreviewProtocol;
import net.methanium.veiled.network.payload.documents.BookReferencePayload;
import net.methanium.veiled.network.view.*;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

final class SetupPublicRulesPreviewScreen extends SetupScreen {
    private final BookAndLettersPanel panel;
    SetupPublicRulesPreviewScreen(Screen back, SetupPreviewProtocol.Result preview) {
        super(back, Component.translatable("screen.veiled.dashboard.public_preview"));
        var document = new PublicReferenceDocument(new ReferenceKey(preview.epoch(), BookReferencePayload.WAITING),
            preview.editGeneration(), new PublicReferenceContent(preview.book(), preview.publicSettings(), java.util.List.of()));
        panel = new BookAndLettersPanel(this, () -> minecraft.options.mainHand().get(), () -> null, LetterKind.RULES, document);
    }
    @Override protected void init() {
        panel.inputBottom(height - 26);
        panel.init(width, height); addWidget(panel);
        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back"), ignored -> goBack())
            .bounds(width / 2 - 60, height - 24, 120, 20).build());
    }
    @Override public void tick() { panel.tick(); }
    @Override public void extractBackground(GuiGraphicsExtractor g, int x, int y, float delta) {
        super.extractBackground(g, x, y, delta); panel.extractBackground(g, x, y, delta);
    }
    @Override public void extractRenderState(GuiGraphicsExtractor g, int x, int y, float delta) {
        panel.extractRenderState(g, x, y, delta); super.extractRenderState(g, x, y, delta);
    }
    @Override public void refreshFromView() {}
    @Override public void removed() { panel.removed(); super.removed(); }
}
