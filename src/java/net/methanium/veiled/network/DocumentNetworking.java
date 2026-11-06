package net.methanium.veiled.network;

import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.item.ItemKind;
import net.methanium.veiled.game.item.ItemLocation;
import net.methanium.veiled.network.payload.documents.DocumentViewPayload;
import net.methanium.veiled.network.payload.documents.EditDocumentPayload;
import net.methanium.veiled.network.payload.documents.RequestDocumentPayload;
import net.methanium.veiled.network.payload.documents.TearOutPagePayload;
import net.methanium.veiled.server.ServerRuntime;

public final class DocumentNetworking {
    private DocumentNetworking() {}

    public static void registerTypes() {
        PayloadTypeRegistry.serverboundPlay().register(RequestDocumentPayload.TYPE, RequestDocumentPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(EditDocumentPayload.TYPE, EditDocumentPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(TearOutPagePayload.TYPE, TearOutPagePayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(DocumentViewPayload.TYPE, DocumentViewPayload.CODEC);
    }

    public static void registerServer() {
        ServerPlayNetworking.registerGlobalReceiver(RequestDocumentPayload.TYPE, (payload, context) -> {
            var player = context.player();
            try {
                GameSession session = requirePhysicalSession(player, payload.matchId());
                sendPage(player, session, payload.notebookId(), payload.page());
            } catch (RuntimeException failure) {
                reportFailure(player, "request_document", failure);
            }
        });
        ServerPlayNetworking.registerGlobalReceiver(EditDocumentPayload.TYPE, (payload, context) -> {
            var player = context.player();
            try {
                GameSession session = requirePhysicalSession(player, payload.matchId());
                session.itemOperations().editNotebookPage(player.getUUID(), payload.requestId(), payload.notebookId(),
                    payload.page(), payload.revision(), payload.text());
                sendPage(player, session, payload.notebookId(), payload.page());
            } catch (RuntimeException failure) {
                reportFailure(player, "edit_document", failure);
            }
        });
        ServerPlayNetworking.registerGlobalReceiver(TearOutPagePayload.TYPE, (payload, context) -> {
            var player = context.player();
            try {
                GameSession session = requirePhysicalSession(player, payload.matchId());
                if (payload.destinationSlot() < 0 || payload.destinationSlot() >= 9
                        || !player.getInventory().getItem(payload.destinationSlot()).isEmpty()) {
                    throw new IllegalArgumentException("Tear-out destination is unavailable");
                }
                var result = session.itemOperations().tearOutPage(player.getUUID(), payload.requestId(),
                    payload.notebookId(), payload.page(), payload.destinationSlot(), payload.revision(),
                    context.server().getTickCount());
                if (result.status() != net.methanium.veiled.game.item.ItemOperationResult.Status.SUCCEEDED) {
                    throw new IllegalStateException("Notebook tear-out rejected: " + result.error());
                }
                session.host().reconcileMatchInventory(session, player.getUUID());
                sendPage(player, session, payload.notebookId(), payload.page());
            } catch (RuntimeException failure) {
                reportFailure(player, "tear_out_page", failure);
            }
        });
    }

    private static GameSession requireSession(net.minecraft.server.MinecraftServer server, UUID matchId, UUID playerId) {
        GameSession session = ServerRuntime.get(server).session();
        if (session == null || !session.matchId().value().equals(matchId)) throw new IllegalStateException("Match is not active");
        session.requireParticipant(playerId);
        return session;
    }

    private static GameSession requirePhysicalSession(net.minecraft.server.level.ServerPlayer player, UUID matchId) {
        var manager = ServerRuntime.get(player.level().getServer());
        GameSession session = requireSession(player.level().getServer(), matchId, player.getUUID());
        if (!net.methanium.veiled.server.item.MatchPhysicalAccess.participant(manager, session, player)) {
            throw new IllegalStateException("Item interaction unavailable");
        }
        return session;
    }

    public static void openNotebookPage(net.minecraft.server.level.ServerPlayer player,
            GameSession session, UUID notebookId, int page) {
        requirePhysicalSession(player, session.matchId().value());
        sendPage(player, session, notebookId, page);
    }

    private static void sendPage(net.minecraft.server.level.ServerPlayer player, GameSession session, UUID notebookId, int page) {
        var item = session.items().require(notebookId);
        if (item.kind() != ItemKind.NOTEBOOK || !(item.location() instanceof ItemLocation.Held held)
                || !held.playerId().equals(player.getUUID())) throw new IllegalStateException("Notebook is not held");
        var record = session.documents().notebookPage(notebookId, page);
        ServerPlayNetworking.send(player, new DocumentViewPayload(session.matchId().value(), notebookId,
            record == null ? new UUID(0, 0) : record.id(), page, record == null ? 0 : record.revision(),
            record == null ? "" : record.text(), record != null));
    }

    private static void reportFailure(net.minecraft.server.level.ServerPlayer player, String action, Throwable failure) {
        VeiledNetworking.sendFailure(player, action,
            new net.methanium.veiled.server.diagnostic.OperationContext("error.veiled.operation.action", List.of(action)), failure);
    }
}
