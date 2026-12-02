package net.methanium.veiled.network.receiver.inventory;

import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.methanium.veiled.network.payload.inventory.BeginItemThrowPayload;
import net.methanium.veiled.network.payload.inventory.CameraAttachmentInfoPayload;
import net.methanium.veiled.network.payload.inventory.CancelInventoryOpeningPayload;
import net.methanium.veiled.network.payload.inventory.CancelItemThrowPayload;
import net.methanium.veiled.network.payload.inventory.ChangeItemPopupPagePayload;
import net.methanium.veiled.network.payload.inventory.CloseItemPopupPayload;
import net.methanium.veiled.network.payload.inventory.FinishItemThrowPayload;
import net.methanium.veiled.network.payload.inventory.HandStatePayload;
import net.methanium.veiled.network.payload.inventory.InteractGroundItemPayload;
import net.methanium.veiled.network.payload.inventory.InventoryOperationResultPayload;
import net.methanium.veiled.network.payload.inventory.InventoryOutcomePayload;
import net.methanium.veiled.network.payload.inventory.ItemPopupFeedbackPayload;
import net.methanium.veiled.network.payload.inventory.PopupActionPayload;
import net.methanium.veiled.network.payload.inventory.PopupStatePayload;
import net.methanium.veiled.network.payload.inventory.RequestVeiledInventoryPayload;
import net.methanium.veiled.network.payload.inventory.SetActiveItemPopupPayload;
import net.methanium.veiled.network.receiver.common.ParticipantRequestRoute;

// Every serverbound inventory request is admitted through its declared participant route.
public final class InventoryNetworking {
    private InventoryNetworking() {}

    public static void registerTypes() {
        var serverbound = PayloadTypeRegistry.serverboundPlay();
        serverbound.register(BeginItemThrowPayload.TYPE, BeginItemThrowPayload.CODEC);
        serverbound.register(FinishItemThrowPayload.TYPE, FinishItemThrowPayload.CODEC);
        serverbound.register(CancelItemThrowPayload.TYPE, CancelItemThrowPayload.CODEC);
        serverbound.register(InteractGroundItemPayload.TYPE, InteractGroundItemPayload.CODEC);
        serverbound.register(RequestVeiledInventoryPayload.TYPE, RequestVeiledInventoryPayload.CODEC);
        serverbound.register(CancelInventoryOpeningPayload.TYPE, CancelInventoryOpeningPayload.CODEC);
        serverbound.register(SetActiveItemPopupPayload.TYPE, SetActiveItemPopupPayload.CODEC);
        serverbound.register(CloseItemPopupPayload.TYPE, CloseItemPopupPayload.CODEC);
        serverbound.register(ChangeItemPopupPagePayload.TYPE, ChangeItemPopupPagePayload.CODEC);
        serverbound.register(PopupActionPayload.TYPE, PopupActionPayload.CODEC);
        serverbound.register(InventoryOutcomePayload.TYPE, InventoryOutcomePayload.CODEC);

        var clientbound = PayloadTypeRegistry.clientboundPlay();
        clientbound.register(PopupStatePayload.TYPE, PopupStatePayload.CODEC);
        clientbound.register(ItemPopupFeedbackPayload.TYPE, ItemPopupFeedbackPayload.CODEC);
        clientbound.register(CameraAttachmentInfoPayload.TYPE, CameraAttachmentInfoPayload.CODEC);
        clientbound.register(InventoryOperationResultPayload.TYPE, InventoryOperationResultPayload.CODEC);
        clientbound.register(HandStatePayload.TYPE, HandStatePayload.CODEC);
    }

    public static void registerServer() {
        ParticipantRequestRoute.INVENTORY_OPEN.registerReplayable(InventoryOperationController.openHandler());
        ParticipantRequestRoute.INVENTORY_CANCEL.registerReplayable(InventoryOperationController.cancelHandler());
        ParticipantRequestRoute.POPUP_OPEN.registerReplayable(InventoryOperationController.popupOpenHandler());
        ParticipantRequestRoute.POPUP_PAGE.registerReplayable(InventoryOperationController.popupPageHandler());
        ParticipantRequestRoute.POPUP_CLOSE.registerReplayable(InventoryOperationController.popupCloseHandler());
        ParticipantRequestRoute.POPUP_ACTION.registerReplayable(InventoryOperationController.popupActionHandler());
        ParticipantRequestRoute.GROUND_INTERACTION.registerReplayable(InventoryOperationController.groundHandler());
        ParticipantRequestRoute.THROW_BEGIN.registerReplayable(InventoryOperationController.throwBeginHandler());
        ParticipantRequestRoute.THROW_FINISH.registerReplayable(InventoryOperationController.throwFinishHandler());
        ParticipantRequestRoute.THROW_CANCEL.registerReplayable(InventoryOperationController.throwCancelHandler());
        ParticipantRequestRoute.registerInventoryOutcome();
    }
}
