package net.methanium.veiled.client.screen.inventory;

import net.methanium.veiled.client.screen.*;
import net.methanium.veiled.client.screen.diagram.DiagramInteractionController;
import net.methanium.veiled.client.screen.diagram.PlayerDiagramRenderer;

import net.methanium.veiled.client.screen.inventory.HotbarLayout;
import net.methanium.veiled.client.screen.inventory.HotbarRenderer;

import net.methanium.veiled.network.view.gameplay.PlayerGameView;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

public final class InventoryOpeningScreen extends Screen {
    private final PlayerGameView view;
    private final PlayerDiagramRenderer diagram = new PlayerDiagramRenderer();
    private final DiagramInteractionController interaction = new DiagramInteractionController();

    public InventoryOpeningScreen(PlayerGameView view) {
        super(Component.translatable("screen.veiled.main"));
        this.view = view;
        interaction.reconcile(view);
    }

    @Override protected void init() {
        addRenderableWidget(Button.builder(Component.translatable("gui.cancel"), ignored -> onClose())
            .bounds(Math.max(0, width / 2 - 50), tableCenter() + 4, Math.min(100, width), 20).build());
    }

    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        if (minecraft.player != null) {
            HotbarRenderer.extract(graphics, minecraft.player, HotbarLayout.x(width), HotbarLayout.y(height));
        }
        diagram.extract(graphics, minecraft, view, VeiledScreenLayout.calculate(width, height, view.tableLayout().seatCount()).diagram(),
            interaction.snapshot(), mouseX, mouseY);
        graphics.centeredText(font, Component.translatable("screen.veiled.inventory.opening"), width / 2, tableCenter() - 12, 0xFFF2E8D2);
        super.extractRenderState(graphics, mouseX, mouseY, delta);
    }

    private int tableCenter() {
        var table = VeiledScreenLayout.calculate(width, height, view.tableLayout().seatCount()).table();
        return (table.top() + table.bottom()) / 2;
    }

    @Override public boolean keyPressed(KeyEvent event) {
        if (minecraft.options.keyInventory.matches(event)) { onClose(); return true; }
        return super.keyPressed(event);
    }

    @Override public boolean isPauseScreen() { return false; }
}
