package net.methanium.veiled.client.screen.diagram;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.client.session.*;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.input.MouseButtonEvent;
import net.methanium.veiled.client.session.ClientGameState;

public final class DiagramInputAdapter {
    private final PlayerDiagramRenderer diagram;
    private final DiagramInteractionController interaction;

    public DiagramInputAdapter(PlayerDiagramRenderer diagram, DiagramInteractionController interaction) {
        this.diagram = diagram;
        this.interaction = interaction;
    }

    public boolean click(MouseButtonEvent event, boolean insideDiagram, Runnable resetRolePage, Runnable rebuild) {
        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT || !interaction.active()
                || interaction.pendingSubmission() || !insideDiagram) return false;
        DiagramPlayer target = diagram.playerAt(event.x(), event.y());
        if (target == null || ClientGameState.view() == null) return true;
        interaction.clickPlayer(target.player().id());
        if (interaction.rolePickerOpen()) resetRolePage.run();
        rebuild.run();
        return true;
    }
}
