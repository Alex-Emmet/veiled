package net.methanium.veiled.client.hosting;

import com.mojang.blaze3d.platform.InputConstants;
import net.methanium.veiled.client.screen.book.workspace.LetterPaperRenderer;
import net.methanium.veiled.client.screen.setup.room.BookUi;
import net.methanium.veiled.client.screen.widgets.UiRect;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.PlayerFaceExtractor;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.component.ResolvableProfile;

/** The letter a guest reads while the host decides. The connecting screen keeps driving the connection. */
final class KnockScreen extends Screen {
    private final ConnectScreen connecting;
    private final GuestAttempt attempt;
    private final ResolvableProfile face;
    private final LetterPaperRenderer paper = new LetterPaperRenderer(
        Identifier.fromNamespaceAndPath("veiled", "textures/gui/sprites/ui/spritesheets/letter.png"), false);

    KnockScreen(ConnectScreen connecting, GuestAttempt attempt) {
        super(Component.translatable("lobby.veiled.knock.title", attempt.expected().hostDisplayName()));
        this.connecting = connecting;
        this.attempt = attempt;
        face = ResolvableProfile.createUnresolved(attempt.expected().hostDisplayName());
    }

    private UiRect paper() {
        int paperWidth = Math.min(width - 8, Math.max(220, font.width(BookUi.bold(title)) + 44));
        return new UiRect((width - paperWidth) / 2, (height - 150) / 2, (width + paperWidth) / 2, (height + 150) / 2);
    }

    @Override protected void init() {
        addRenderableWidget(Button.builder(Component.translatable("lobby.veiled.knock.stop"), button -> stop())
            .bounds(width / 2 - 60, paper().top() + 108, 120, 20).build());
    }
    @Override public void tick() { connecting.tick(); }

    private void stop() {
        attempt.close();
        minecraft.gui.setScreen(new TitleScreen());
    }

    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        var area = paper();
        paper.extract(graphics, area, 6, false, false);
        PlayerFaceExtractor.extractRenderState(graphics, face, width / 2 - 12, area.top() + 20, 24);
        line(graphics, area.top() + 52, BookUi.bold(title), BookUi.INK);
        line(graphics, area.top() + 68, Component.translatable("lobby.veiled.knock.map", attempt.expected().mapDisplayName()), BookUi.FADE);
        line(graphics, area.top() + 84, Component.translatable("lobby.veiled.knock.waiting", attempt.expected().hostDisplayName()), BookUi.INK);
        super.extractRenderState(graphics, mouseX, mouseY, delta);
    }
    private void line(GuiGraphicsExtractor graphics, int y, Component text, int color) {
        int room = paper().width() - 36;
        String line = text.getString();
        if (font.width(text) > room) line = font.substrByWidth(text, room - font.width("…")).getString() + "…";
        var styled = Component.literal(line).withStyle(text.getStyle());
        graphics.text(font, styled, (width - font.width(styled)) / 2, y, color, false);
    }

    @Override public boolean keyPressed(KeyEvent event) {
        if (event.key() != InputConstants.KEY_ESCAPE) return super.keyPressed(event);
        stop();
        return true;
    }
    @Override public boolean shouldCloseOnEsc() { return false; }
}
