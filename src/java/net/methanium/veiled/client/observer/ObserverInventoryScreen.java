package net.methanium.veiled.client.observer;

import net.methanium.veiled.server.item.inventory.*;

import net.methanium.veiled.client.session.*;
import net.methanium.veiled.client.setup.*;

import java.util.Objects;
import net.methanium.veiled.client.session.ClientAudienceState;
import net.methanium.veiled.client.setup.ClientRoomState;
import net.methanium.veiled.client.screen.diagram.ObserverSeating;
import net.methanium.veiled.client.screen.inventory.HotbarInventoryScreen;
import net.methanium.veiled.item.VeiledItems;
import net.methanium.veiled.server.item.inventory.ObserverInventoryMenu;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;

public final class ObserverInventoryScreen extends HotbarInventoryScreen<ObserverInventoryMenu> {
    private final ObserverSeating seating = new ObserverSeating();
    public ObserverInventoryScreen(ObserverInventoryMenu menu, Player player, Component title) { super(menu, player, title); }
    @Override protected void initVeiledWidgets() {}
    @Override protected void extractVeiledBackground(GuiGraphicsExtractor graphics, int x, int y, float delta) {
        var view = ClientAudienceState.view();
        if (view != null) seating.render(graphics, minecraft, view.match(), 8, 20, width - 8, height - 48, x, y);
    }
    @Override protected void slotClicked(Slot slot, int slotId, int button, ContainerInput input) {
        if (slot != null && input == ContainerInput.PICKUP && button == 0 && slot.getItem().getItem() == VeiledItems.GRIMOIRE)
            ClientObserverGrimoireState.open(slot.getItem());
    }
    @Override protected void containerTick() {
        super.containerTick();
        var data = menu.openingData();
        if (!ClientAudienceState.inObservedMatch() || ClientRoomState.view() == null
                || !data.roomEpoch().equals(ClientRoomState.view().roomEpoch())
                || !Objects.equals(data.matchId(), ClientAudienceState.matchId())
                || !Objects.equals(data.observerSessionId(), ClientAudienceState.observerSessionId())) onClose();
    }
}
