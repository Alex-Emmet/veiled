package net.methanium.veiled.client.observer;

import net.methanium.veiled.client.session.*;
import net.methanium.veiled.client.setup.*;

import java.util.Objects;
import java.util.UUID;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.client.session.ClientAudienceState;
import net.methanium.veiled.client.setup.ClientRoomState;
import net.methanium.veiled.item.VeiledItems;
import net.methanium.veiled.network.payload.observer.ObserverGrimoirePayload;
import net.methanium.veiled.network.payload.observer.ObserverReferencePayload;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.world.item.ItemStack;

public final class ClientObserverGrimoireState {
    private static ObserverReferencePayload request;
    private static ObserverGrimoirePayload accepted;
    private static GrimoireDisplayModel display;
    private static Screen openingFrom;
    private ClientObserverGrimoireState() {}

    public static boolean open(ItemStack stack) {
        if (!ClientAudienceState.inObservedMatch() || stack.getItem() != VeiledItems.GRIMOIRE
                || ClientRoomState.view() == null) return false;
        String id = stack.get(VeiledItems.ITEM_INSTANCE);
        Long revision = stack.get(VeiledItems.ITEM_REVISION);
        if (id == null || revision == null || revision < 0) return false;
        UUID item;
        try { item = UUID.fromString(id); } catch (IllegalArgumentException malformed) { return false; }
        close();
        request = new ObserverReferencePayload(ClientRoomState.view().roomEpoch(), ClientAudienceState.matchId(),
            ClientAudienceState.observerSessionId(), UUID.randomUUID(), item, revision, true);
        openingFrom = Minecraft.getInstance().gui.screen();
        ClientPlayNetworking.send(request);
        return true;
    }

    public static void receive(ObserverGrimoirePayload next) {
        if (request == null || !next.requestId().equals(request.requestId())
                || !next.observerSessionId().equals(request.observerSessionId())
                || !next.roomEpoch().equals(request.roomEpoch())
                || !next.publicView().matchId().equals(request.matchId())
                || !Objects.equals(ClientAudienceState.observerSessionId(), request.observerSessionId())
                || ClientRoomState.view() == null || !next.roomEpoch().equals(ClientRoomState.view().roomEpoch())) return;
        var publicView = ClientAudienceState.view();
        if (publicView == null || publicView.match().revision() > next.publicView().revision()) return;
        if (accepted != null && (next.grimoireRevision() < accepted.grimoireRevision()
                || next.publicView().revision() < accepted.publicView().revision())) return;
        boolean opening = accepted == null;
        if (opening && Minecraft.getInstance().gui.screen() != openingFrom) { close(); return; }
        accepted = next;
        var names = next.publicView().players().stream().collect(java.util.stream.Collectors.toMap(
            net.methanium.veiled.network.view.gameplay.publicview.PlayerPublicView::id, net.methanium.veiled.network.view.gameplay.publicview.PlayerPublicView::name));
        display = new GrimoireDisplayModel(next.publicView().matchId(), names, next.grimoire().grimoire(),
            next.grimoireRevision(), next.publicView().revision());
        ClientAudienceState.receive(next.publicView());
        if (opening) {
            var screen = net.methanium.veiled.client.screen.book.screen.GrimoireScreen.observer(openingFrom);
            ObserverReferenceNavigation.register(screen, request.requestId());
            Minecraft.getInstance().gui.setScreen(screen);
        }
    }

    public static GrimoireDisplayModel view() { return display; }

    public static void tick(Minecraft client) {
        if (request == null) return;
        if (!Objects.equals(ClientAudienceState.observerSessionId(), request.observerSessionId())
                || !ClientAudienceState.inObservedMatch()
                || accepted != null && !request.requestId().equals(ObserverReferenceNavigation.request(client.gui.screen()))) close();
    }
    public static void invalidate() {
        request = null;
        accepted = null;
        display = null;
        openingFrom = null;
    }
    public static void close() {
        var closing = request;
        invalidate();
        if (closing != null && Minecraft.getInstance().getConnection() != null)
            ClientPlayNetworking.send(new ObserverReferencePayload(closing.roomEpoch(), closing.matchId(),
                closing.observerSessionId(), closing.requestId(), closing.itemId(), closing.itemRevision(), false));
    }
}
