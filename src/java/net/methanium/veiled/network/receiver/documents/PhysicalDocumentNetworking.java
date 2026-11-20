package net.methanium.veiled.network.receiver.documents;

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.game.items.document.DocumentReadService;
import net.methanium.veiled.network.payload.documents.PhysicalDocumentReadResultPayload;
import net.methanium.veiled.network.payload.documents.PhysicalDocumentReadResultPayload.Rejection;
import net.methanium.veiled.network.payload.inventory.PopupActionPayload;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.item.inventory.VeiledInventoryMenu;
import net.methanium.veiled.server.item.physical.MatchPhysicalAccess;
import net.minecraft.server.level.ServerPlayer;

public final class PhysicalDocumentNetworking {
    private PhysicalDocumentNetworking() {}

    public static void read(ServerPlayer player, VeiledInventoryMenu menu, PopupActionPayload request) {
        var result = readResult(player, menu, request);
        if (result instanceof PhysicalDocumentReadResultPayload.Success) {
            ServerPlayNetworking.send(player, menu.closePopup());
            menu.broadcastChanges();
        }
        ServerPlayNetworking.send(player, new PhysicalDocumentReadResultPayload(request.requestId(), result));
    }

    private static PhysicalDocumentReadResultPayload.Result readResult(ServerPlayer player, VeiledInventoryMenu menu,
            PopupActionPayload request) {
        if (menu == null || !menu.matchesPopup(request.popupSessionId(), request.generation())) return Rejection.STALE_POPUP;
        var manager = ServerRuntime.get(player.level().getServer());
        var session = manager.session();
        if (request.targetPlayer() != null || request.targetItemId() != null
                || !MatchPhysicalAccess.mutation(manager, session, player)) return Rejection.DENIED;
        var source = menu.validatedPopupSource(player);
        if (source == null) return Rejection.STALE_POPUP;
        return switch (session.itemSystems().documentReads().readHeld(player.getUUID(), source.id())) {
            case DocumentReadService.Snapshot snapshot -> new PhysicalDocumentReadResultPayload.Success(session.matchId().value(), snapshot);
            case DocumentReadService.Failure.NOT_HELD -> Rejection.NOT_HELD;
            case DocumentReadService.Failure.NOT_A_DOCUMENT -> Rejection.NOT_A_DOCUMENT;
            case DocumentReadService.Failure.INVALID_ATTACHMENT -> {
                ServerRuntime.recordFailure(player.level().getServer(), PerformanceStage.SERVER_INVENTORY_ENFORCEMENT,
                    new IllegalStateException("Held physical document has an invalid attachment"), null);
                yield Rejection.UNAVAILABLE;
            }
        };
    }
}
