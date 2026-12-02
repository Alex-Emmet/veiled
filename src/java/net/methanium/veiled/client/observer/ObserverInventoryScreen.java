package net.methanium.veiled.client.observer;

import java.util.Objects;
import net.methanium.veiled.client.session.ClientAudienceState;
import net.methanium.veiled.client.setup.ClientRoomState;
import net.methanium.veiled.client.screen.diagram.ObserverSeating;
import net.methanium.veiled.client.screen.inventory.HotbarInventoryScreen;
import net.methanium.veiled.network.payload.observer.ObserverGrimoirePayload;
import net.methanium.veiled.network.view.gameplay.publicview.PlayerPublicView;
import net.methanium.veiled.server.item.inventory.ObserverInventoryMenu;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;

public final class ObserverInventoryScreen extends HotbarInventoryScreen<ObserverInventoryMenu> {
    private final ObserverSeating seating = new ObserverSeating();
    private GrimoireDisplayModel grimoire;

    public ObserverInventoryScreen(ObserverInventoryMenu menu, Player player, Component title) { super(menu, player, title); }
    @Override protected void initVeiledWidgets() {}
    @Override protected void extractVeiledBackground(GuiGraphicsExtractor graphics, int x, int y, float delta) {
        var view = ClientAudienceState.view();
        if (view != null) seating.render(graphics, minecraft, view.match(), grimoire(),
            8, 20, width - 8, height - 48, x, y);
    }

    @Override protected void slotClicked(Slot slot, int slotId, int button, ContainerInput input) {}

    public GrimoireDisplayModel grimoire() {
        return currentAssociation() ? grimoire : null;
    }

    void receive(ObserverGrimoirePayload next) {
        var data = menu.openingData();
        var publicView = next.publicView();
        if (!currentAssociation() || !data.requestId().equals(next.requestId()) || !data.roomEpoch().equals(next.roomEpoch())
                || !data.observerSessionId().equals(next.observerSessionId()) || !data.matchId().equals(publicView.matchId())) return;

        if (grimoire != null && (next.grimoireRevision() < grimoire.revision()
                || publicView.revision() < grimoire.publicRevision())) return;

        var names = publicView.players().stream().collect(java.util.stream.Collectors.toMap(PlayerPublicView::id, PlayerPublicView::name));
        grimoire = new GrimoireDisplayModel(publicView.matchId(), names, next.grimoire().grimoire(),
            next.grimoireRevision(), publicView.revision());
        ClientAudienceState.receive(publicView);
    }

    @Override protected void containerTick() {
        super.containerTick();
        if (!currentAssociation()) onClose();
    }

    private boolean currentAssociation() {
        var data = menu.openingData();
        return ClientAudienceState.inObservedMatch() && ClientRoomState.view() != null
            && data.roomEpoch().equals(ClientRoomState.view().roomEpoch())
            && Objects.equals(data.matchId(), ClientAudienceState.matchId())
            && Objects.equals(data.observerSessionId(), ClientAudienceState.observerSessionId());
    }
}
