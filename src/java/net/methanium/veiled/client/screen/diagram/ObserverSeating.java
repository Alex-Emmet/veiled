package net.methanium.veiled.client.screen.diagram;

import net.methanium.veiled.client.observer.GrimoireDisplayModel;
import net.methanium.veiled.network.view.gameplay.publicview.PublicMatchView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;

public final class ObserverSeating {
    private final PlayerDiagramRenderer diagram = new PlayerDiagramRenderer();

    public void render(GuiGraphicsExtractor graphics, Minecraft client, PublicMatchView view, GrimoireDisplayModel grimoire,
            int left, int top, int right, int bottom, int mouseX, int mouseY) {
        diagram.extractPublic(graphics, client, view, grimoire, new DiagramViewport(left, top, right, bottom), mouseX, mouseY);
    }
}
