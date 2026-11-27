package net.methanium.veiled.network.receiver.documents;

import net.methanium.veiled.network.receiver.common.ParticipantRequestRoute;
import net.methanium.veiled.network.receiver.common.ParticipantSessionAccess;

import net.methanium.veiled.game.items.item.model.*;
import net.methanium.veiled.server.item.physical.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.network.VeiledNetworking;
import net.methanium.veiled.network.*;
import net.methanium.veiled.network.codec.cartography.*;
import net.methanium.veiled.network.codec.common.*;
import net.methanium.veiled.network.codec.gameplay.*;
import net.methanium.veiled.network.codec.reference.*;
import net.methanium.veiled.network.codec.setup.*;
import net.methanium.veiled.network.payload.gameplay.action.*;
import net.methanium.veiled.network.payload.gameplay.feedback.*;
import net.methanium.veiled.network.payload.gameplay.meeting.*;
import net.methanium.veiled.network.payload.gameplay.shop.*;
import net.methanium.veiled.network.payload.gameplay.spatial.*;
import net.methanium.veiled.network.payload.setup.map.*;
import net.methanium.veiled.network.payload.setup.room.*;
import net.methanium.veiled.network.payload.setup.roster.*;
import net.methanium.veiled.network.payload.setup.settings.*;
import net.methanium.veiled.network.payload.setup.snapshot.*;
import net.methanium.veiled.network.projection.gameplay.*;
import net.methanium.veiled.network.projection.reference.*;
import net.methanium.veiled.network.receiver.documents.*;
import net.methanium.veiled.network.receiver.gameplay.*;
import net.methanium.veiled.network.receiver.inventory.*;
import net.methanium.veiled.network.receiver.mapeditor.*;
import net.methanium.veiled.network.receiver.photography.*;
import net.methanium.veiled.network.receiver.setup.*;
import net.methanium.veiled.network.receiver.spatial.*;


import java.util.List;
import java.util.UUID;
import net.methanium.veiled.game.items.document.NotebookOperationOutcome;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.items.item.model.ItemKind;
import net.methanium.veiled.game.items.item.model.ItemLocation;
import net.methanium.veiled.network.payload.documents.DocumentViewPayload;
import net.methanium.veiled.network.payload.documents.EditDocumentPayload;
import net.methanium.veiled.network.payload.documents.RequestDocumentPayload;
import net.methanium.veiled.network.payload.documents.TearOutPagePayload;
import net.methanium.veiled.server.ServerRuntime;

public final class DocumentNetworking {
    private DocumentNetworking() {}

    public static void registerTypes() {
        PayloadTypeRegistry.clientboundPlay().register(
            net.methanium.veiled.network.payload.documents.PhysicalDocumentReadResultPayload.TYPE,
            net.methanium.veiled.network.payload.documents.PhysicalDocumentReadResultPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(net.methanium.veiled.network.payload.documents.RequestPublicReferencesPayload.TYPE,
            net.methanium.veiled.network.payload.documents.RequestPublicReferencesPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(net.methanium.veiled.network.payload.documents.BookReferencePayload.TYPE,
            net.methanium.veiled.network.payload.documents.BookReferencePayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(RequestDocumentPayload.TYPE, RequestDocumentPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(EditDocumentPayload.TYPE, EditDocumentPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(TearOutPagePayload.TYPE, TearOutPagePayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(DocumentViewPayload.TYPE, DocumentViewPayload.CODEC);
    }

    public static void registerServer() {
        ServerPlayNetworking.registerGlobalReceiver(net.methanium.veiled.network.payload.documents.RequestPublicReferencesPayload.TYPE,
            (payload, context) -> ServerRuntime.get(context.server()).configuration().requestReferences(context.player(), payload.roomEpoch()));
        ParticipantRequestRoute.DOCUMENT_READ.register((payload, context) -> {
            var player = context.player();
            try {
                GameSession session = ParticipantSessionAccess.requirePhysical(player, payload.matchId());
                sendPage(player, session, payload.requestId(), payload.notebookId(), payload.page());
            } catch (RuntimeException failure) {
                sendRejected(player, payload.matchId(), payload.requestId(), payload.notebookId(), payload.page(), failure);
                VeiledNetworking.sendFailure(player, "request_document", failure);
            }
        });
        ParticipantRequestRoute.DOCUMENT_EDIT.register((payload, context) -> {
            var player = context.player();
            NotebookOperationOutcome outcome;
            try {
                GameSession session = ParticipantSessionAccess.requirePhysical(player, payload.matchId());
                if (!net.methanium.veiled.game.items.item.transaction.ItemRequestIds.timed(payload.requestId()))
                    throw new IllegalArgumentException("Invalid item request identity");
                outcome = session.itemOperations().editNotebookPage(player.getUUID(), payload.requestId(), payload.notebookId(),
                    payload.page(), payload.revision(), payload.text());
            } catch (RuntimeException failure) {
                sendRejected(player, payload.matchId(), payload.requestId(), payload.notebookId(), payload.page(), failure);
                VeiledNetworking.sendFailure(player, "edit_document", failure);
                return;
            }
            if (outcome instanceof NotebookOperationOutcome.Rejected rejected) {
                sendRejected(player, payload.matchId(), payload.requestId(), payload.notebookId(), payload.page(), failure(rejected.error()));
                return;
            }
            var saved = (NotebookOperationOutcome.Saved) outcome;
            try {
                ServerPlayNetworking.send(player, new DocumentViewPayload(payload.matchId(), payload.requestId(), payload.notebookId(),
                    saved.pageId(), payload.page(), saved.revision(), saved.text(), true, true, new UUID(0, 0), DocumentViewPayload.Failure.NONE));
            } catch (RuntimeException failure) {
                net.methanium.veiled.Veiled.LOGGER.warn("Notebook save result delivery failed", failure);
            }
        });
        ParticipantRequestRoute.DOCUMENT_TEAR.register((payload, context) -> {
            var player = context.player();
            GameSession session = null;
            NotebookOperationOutcome outcome;
            try {
                session = ParticipantSessionAccess.requirePhysical(player, payload.matchId());
                boolean available = payload.destinationSlot() >= 0 && payload.destinationSlot() < 9
                    && player.getInventory().getItem(payload.destinationSlot()).isEmpty();
                if (!net.methanium.veiled.game.items.item.transaction.ItemRequestIds.timed(payload.requestId()))
                    throw new IllegalArgumentException("Invalid item request identity");
                outcome = session.itemOperations().tearOutPage(player.getUUID(), payload.requestId(),
                    payload.notebookId(), payload.page(), payload.destinationSlot(), payload.revision(),
                    session.currentTick(), available);
            } catch (net.methanium.veiled.game.items.item.transaction.ItemCommitFailureException failure) {
                net.methanium.veiled.server.ServerRuntime.get(context.server()).recordItemCommitFault(session, failure);
                VeiledNetworking.sendFailure(player, "tear_out_page", failure);
                return;
            } catch (RuntimeException failure) {
                sendRejected(player, payload.matchId(), payload.requestId(), payload.notebookId(), payload.page(), failure);
                VeiledNetworking.sendFailure(player, "tear_out_page", failure);
                return;
            }
            if (outcome instanceof NotebookOperationOutcome.Rejected rejected) {
                sendRejected(player, payload.matchId(), payload.requestId(), payload.notebookId(), payload.page(), failure(rejected.error()));
                return;
            }
            var committed = (NotebookOperationOutcome.TornOut) outcome;
            try { session.host().reconcileMatchInventory(session, player.getUUID()); }
            catch (RuntimeException failure) { net.methanium.veiled.Veiled.LOGGER.warn("Notebook inventory reconciliation failed", failure); }
            try {
                ServerPlayNetworking.send(player, new DocumentViewPayload(payload.matchId(), payload.requestId(),
                    payload.notebookId(), committed.pageId(), payload.page(), committed.revision(),
                    "", false, true, committed.itemId(), DocumentViewPayload.Failure.NONE));
            } catch (RuntimeException failure) {
                net.methanium.veiled.Veiled.LOGGER.warn("Notebook tear-out result delivery failed", failure);
            }
        });
    }





    public static void openNotebookPage(net.minecraft.server.level.ServerPlayer player,
            GameSession session, UUID requestId, UUID notebookId, int page) {
        ParticipantSessionAccess.requirePhysical(player, session.matchId().value());
        sendPage(player, session, requestId, notebookId, page);
    }

    private static void sendPage(net.minecraft.server.level.ServerPlayer player, GameSession session, UUID requestId, UUID notebookId, int page) {
        var item = session.items().require(notebookId);
        if (item.kind() != ItemKind.NOTEBOOK || !(item.location() instanceof ItemLocation.Held held)
                || !held.playerId().equals(player.getUUID())) throw new IllegalStateException("Notebook is not held");
        var record = session.documents().notebookPage(notebookId, page);
        sendRecord(player, session, requestId, notebookId, page, record);
    }

    private static DocumentViewPayload.Failure failure(net.methanium.veiled.game.items.item.model.ItemOperationResult.ItemError error) {
        return switch (error) {
            case STALE_REVISION -> DocumentViewPayload.Failure.STALE_REVISION;
            case SLOT_OCCUPIED -> DocumentViewPayload.Failure.SLOT_OCCUPIED;
            case NOT_OWNER -> DocumentViewPayload.Failure.NOT_OWNER;
            case INVALID_TARGET -> DocumentViewPayload.Failure.INVALID_TARGET;
            default -> DocumentViewPayload.Failure.REJECTED;
        };
    }

    private static void sendRejected(net.minecraft.server.level.ServerPlayer player, UUID match, UUID request, UUID notebook, int page, RuntimeException failure) {
        sendRejected(player, match, request, notebook, page,
            failure instanceof net.methanium.veiled.game.items.document.StaleDocumentRevisionException
                ? DocumentViewPayload.Failure.STALE_REVISION : DocumentViewPayload.Failure.REJECTED);
    }

    private static void sendRejected(net.minecraft.server.level.ServerPlayer player, UUID match, UUID request, UUID notebook, int page, DocumentViewPayload.Failure failure) {
        ServerPlayNetworking.send(player, new DocumentViewPayload(match, request, notebook, new UUID(0, 0), page, 0, "", false, false, new UUID(0, 0),
            failure));
    }

    private static void sendRecord(net.minecraft.server.level.ServerPlayer player, GameSession session, UUID requestId,
            UUID notebookId, int page, net.methanium.veiled.game.items.document.DocumentRecord record) {
        ServerPlayNetworking.send(player, new DocumentViewPayload(session.matchId().value(), requestId, notebookId,
            record == null ? new UUID(0, 0) : record.id(), page, record == null ? 0 : record.revision(),
            record == null ? "" : record.text(), record != null, true, new UUID(0, 0), DocumentViewPayload.Failure.NONE));
    }


}
