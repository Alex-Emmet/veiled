package net.methanium.veiled.client.screen;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.methanium.veiled.client.ClientGameState;
import net.methanium.veiled.client.ClientBookReferenceState;
import net.methanium.veiled.client.ClientText;

public final class GameResultScreen extends Screen {
    private final VerticalScrollState scroll = new VerticalScrollState();
    private List<FormattedCharSequence> rows = List.of();

    public GameResultScreen() { super(Component.translatable("screen.veiled.result.title")); }

    @Override
    protected void init() {
        var result = ClientGameState.lastResult();
        var lines = new ArrayList<FormattedCharSequence>();
        if (result != null) {
            lines.addAll(font.split(Component.translatable("screen.veiled.result.winner",
                ClientText.team(result.winningTeam())), contentWidth()));
            lines.add(FormattedCharSequence.EMPTY);
            lines.addAll(font.split(Component.translatable(result.descriptionTranslationKey()), contentWidth()));
            lines.add(FormattedCharSequence.EMPTY);
            for (var player : result.players()) {
                Component row = Component.literal(player.name()).append(" · ").append(GameResultText.roleAndStatus(player));
                lines.addAll(font.split(row, contentWidth()));
            }
        }
        rows = List.copyOf(lines);
        scroll.clamp(contentHeight(), viewportHeight());
        if (minecraft.player != null && ClientBookReferenceState.view() != null) {
            addRenderableWidget(Button.builder(Component.translatable("gui.veiled.result.open_letters"),
                ignored -> minecraft.gui.setScreen(new BookAndLetterScreen(minecraft.player, this, LetterKind.SUMMARY)))
                .bounds(width / 2 - 100, height - 58, 200, 20).build());
        }
        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back"), ignored -> onClose())
            .bounds(width / 2 - 100, height - 34, 200, 20).build());
    }

    private int contentWidth() { return Math.max(1, Math.min(400, width - 40)); }
    private int contentHeight() { return rows.size() * (font.lineHeight + 6); }
    private int viewportHeight() { return Math.max(0, height - 102); }

    @Override
    public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        return scroll.scroll(vertical, contentHeight(), viewportHeight())
            || super.mouseScrolled(x, y, horizontal, vertical);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        VeiledScreenText.title(graphics, font, title, width);
        int left = (width - contentWidth()) / 2;
        graphics.enableScissor(left, 34, left + contentWidth(), Math.max(34, height - 68));
        int y = 34 - scroll.offset();
        for (var row : rows) {
            graphics.text(font, row, left, y, 0xFFFFFFFF, false);
            y += font.lineHeight + 6;
        }
        graphics.disableScissor();
    }
}
