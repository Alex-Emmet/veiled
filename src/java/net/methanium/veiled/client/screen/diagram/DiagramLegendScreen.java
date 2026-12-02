package net.methanium.veiled.client.screen.diagram;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.client.session.*;

import java.util.ArrayList;
import net.methanium.veiled.client.session.ClientGameState;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

final class DiagramLegendScreen extends Screen {
    private final Screen back;
    private int offset;
    private int contentHeight;

    DiagramLegendScreen(Screen back) {
        super(Component.translatable("gui.veiled.diagram.help"));
        this.back = back;
    }

    @Override protected void init() {
        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back"), ignored -> onClose())
            .bounds(width / 2 - 75, height - 28, 150, 20).build());
    }

    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        var lines = new ArrayList<Component>();
        for (String key : java.util.List.of("selected", "hover", "nomination", "action", "additional", "dead", "unavailable"))
            lines.add(Component.translatable("gui.veiled.diagram.legend." + key));
        var view = ClientGameState.view();
        if (view != null) {
            // Only describe semantic marker types already authorized for this viewer.
            var markers = PlayerDiagramModel.from(view).players().stream()
                .flatMap(player -> PlayerDiagramMarkerResolver.resolve(view, player, DiagramInteractionSnapshot.inactive(), null).stream())
                .distinct().toList();
            for (var marker : markers) lines.add(DiagramMarkerText.description(marker));
        }
        int x = Math.max(16, width / 2 - 180);
        int w = Math.min(360, width - 32);
        int y = 20 - offset;
        graphics.enableScissor(x, 16, x + w, height - 40);
        for (var text : lines) {
            for (var line : font.split(text, w)) { graphics.text(font, line, x, y, 0xFFFFFFFF, false); y += font.lineHeight + 2; }
            y += 8;
        }
        graphics.disableScissor();
        contentHeight = y + offset - 20;
    }

    @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        offset = Math.clamp(offset - (int) (vertical * 20), 0, Math.max(0, contentHeight - (height - 60)));
        return true;
    }
    @Override public void onClose() { minecraft.gui.setScreen(back); }
    @Override public boolean isPauseScreen() { return false; }
}
