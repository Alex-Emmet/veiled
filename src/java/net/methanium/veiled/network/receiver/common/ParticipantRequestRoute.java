package net.methanium.veiled.network.receiver.common;

import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.network.payload.documents.EditDocumentPayload;
import net.methanium.veiled.network.payload.documents.RequestDocumentPayload;
import net.methanium.veiled.network.payload.documents.TearOutPagePayload;
import net.methanium.veiled.network.payload.gameplay.feedback.RequestDeferredPayload;
import net.methanium.veiled.network.payload.gameplay.feedback.RequestDeferredPayload.Context;
import net.methanium.veiled.network.payload.gameplay.feedback.RequestDeferredPayload.Family;
import net.methanium.veiled.network.payload.gameplay.shop.CancelShopOrderPayload;
import net.methanium.veiled.network.payload.gameplay.shop.PlaceShopOrderPayload;
import net.methanium.veiled.network.payload.gameplay.shop.RequestShopViewPayload;
import net.methanium.veiled.network.payload.inventory.BeginItemThrowPayload;
import net.methanium.veiled.network.payload.inventory.CancelInventoryOpeningPayload;
import net.methanium.veiled.network.payload.inventory.CancelItemThrowPayload;
import net.methanium.veiled.network.payload.inventory.ChangeItemPopupPagePayload;
import net.methanium.veiled.network.payload.inventory.CloseItemPopupPayload;
import net.methanium.veiled.network.payload.inventory.FinishItemThrowPayload;
import net.methanium.veiled.network.payload.inventory.InteractGroundItemPayload;
import net.methanium.veiled.network.payload.inventory.InventoryMenuKey;
import net.methanium.veiled.network.payload.inventory.InventoryOutcomePayload;
import net.methanium.veiled.network.payload.inventory.PopupActionPayload;
import net.methanium.veiled.network.payload.inventory.RequestVeiledInventoryPayload;
import net.methanium.veiled.network.payload.inventory.SetActiveItemPopupPayload;
import net.methanium.veiled.network.payload.observer.RequestObserverInventoryPayload;
import net.methanium.veiled.network.payload.photography.CameraCapturePayload;
import net.methanium.veiled.network.payload.photography.CancelCameraCaptureRequestPayload;
import net.methanium.veiled.network.payload.photography.CancelCameraExposurePayload;
import net.methanium.veiled.network.payload.photography.PhotographStatusRequestPayload;
import net.methanium.veiled.network.payload.photography.UploadPhotographPayload;
import net.methanium.veiled.network.payload.setup.room.SetRoomReadyPayload;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.connection.network.AdmissionDecision;
import net.methanium.veiled.server.connection.network.InventoryReplayableHandler;
import net.methanium.veiled.server.connection.network.ParticipantNetworkRuntime.Traffic;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record ParticipantRequestRoute<P extends CustomPacketPayload>(CustomPacketPayload.Type<P> type, Traffic traffic,
        Family family, Function<P, Context> contextKey, Function<P, UUID> operationId) {
    public static final ParticipantRequestRoute<RequestDocumentPayload> DOCUMENT_READ = match(
        RequestDocumentPayload.TYPE, Traffic.READ, Family.DOCUMENT_READ, RequestDocumentPayload::matchId, RequestDocumentPayload::requestId);
    public static final ParticipantRequestRoute<EditDocumentPayload> DOCUMENT_EDIT = match(
        EditDocumentPayload.TYPE, Traffic.PRIVATE, Family.DOCUMENT_EDIT, EditDocumentPayload::matchId, EditDocumentPayload::requestId);
    public static final ParticipantRequestRoute<TearOutPagePayload> DOCUMENT_TEAR = match(
        TearOutPagePayload.TYPE, Traffic.PRIVATE, Family.DOCUMENT_TEAR, TearOutPagePayload::matchId, TearOutPagePayload::requestId);
    public static final ParticipantRequestRoute<RequestShopViewPayload> SHOP_READ = match(
        RequestShopViewPayload.TYPE, Traffic.READ, Family.SHOP_READ, RequestShopViewPayload::matchId, RequestShopViewPayload::openRequestId);
    public static final ParticipantRequestRoute<PlaceShopOrderPayload> SHOP_PURCHASE = match(
        PlaceShopOrderPayload.TYPE, Traffic.PRIVATE, Family.SHOP_PURCHASE, PlaceShopOrderPayload::matchId, PlaceShopOrderPayload::requestId);
    public static final ParticipantRequestRoute<CancelShopOrderPayload> SHOP_CANCEL = match(
        CancelShopOrderPayload.TYPE, Traffic.CONTROL, Family.SHOP_CANCEL, CancelShopOrderPayload::matchId, CancelShopOrderPayload::requestId);
    public static final ParticipantRequestRoute<SetRoomReadyPayload> READY = new ParticipantRequestRoute<>(
        SetRoomReadyPayload.TYPE, Traffic.READY, Family.READY, payload -> new Context.WaitingRoom(payload.token()), SetRoomReadyPayload::operationId);
    public static final ParticipantRequestRoute<CameraCapturePayload> CAMERA_CAPTURE = match(
        CameraCapturePayload.TYPE, Traffic.PRIVATE, Family.CAMERA_CAPTURE, CameraCapturePayload::matchId, CameraCapturePayload::requestId);
    public static final ParticipantRequestRoute<UploadPhotographPayload> PHOTO_UPLOAD = match(
        UploadPhotographPayload.TYPE, Traffic.PRIVATE, Family.PHOTO_UPLOAD, UploadPhotographPayload::matchId, UploadPhotographPayload::exposureId);
    public static final ParticipantRequestRoute<PhotographStatusRequestPayload> PHOTO_STATUS = match(
        PhotographStatusRequestPayload.TYPE, Traffic.CONTROL, Family.PHOTO_STATUS,
        PhotographStatusRequestPayload::matchId, PhotographStatusRequestPayload::exposureId);
    public static final ParticipantRequestRoute<CancelCameraExposurePayload> EXPOSURE_CANCEL = match(
        CancelCameraExposurePayload.TYPE, Traffic.CONTROL, Family.EXPOSURE_CANCEL,
        CancelCameraExposurePayload::matchId, CancelCameraExposurePayload::exposureId);
    public static final ParticipantRequestRoute<CancelCameraCaptureRequestPayload> CAPTURE_CANCEL = match(
        CancelCameraCaptureRequestPayload.TYPE, Traffic.CONTROL, Family.CAPTURE_CANCEL,
        CancelCameraCaptureRequestPayload::matchId, CancelCameraCaptureRequestPayload::requestId);

    public static final ParticipantRequestRoute<RequestVeiledInventoryPayload> INVENTORY_OPEN = match(
        RequestVeiledInventoryPayload.TYPE, Traffic.READ, Family.INVENTORY_OPEN,
        RequestVeiledInventoryPayload::matchId, RequestVeiledInventoryPayload::requestId);
    public static final ParticipantRequestRoute<RequestObserverInventoryPayload> OBSERVER_INVENTORY_OPEN = match(
        RequestObserverInventoryPayload.TYPE, Traffic.READ, Family.OBSERVER_INVENTORY_OPEN,
        RequestObserverInventoryPayload::matchId, RequestObserverInventoryPayload::requestId);
    public static final ParticipantRequestRoute<CancelInventoryOpeningPayload> INVENTORY_CANCEL = menu(
        CancelInventoryOpeningPayload.TYPE, Traffic.CONTROL, Family.INVENTORY_CANCEL,
        CancelInventoryOpeningPayload::menu, CancelInventoryOpeningPayload::operationId);
    public static final ParticipantRequestRoute<SetActiveItemPopupPayload> POPUP_OPEN = menu(
        SetActiveItemPopupPayload.TYPE, Traffic.PRIVATE, Family.POPUP_OPEN,
        SetActiveItemPopupPayload::menu, SetActiveItemPopupPayload::operationId);
    public static final ParticipantRequestRoute<ChangeItemPopupPagePayload> POPUP_PAGE = menu(
        ChangeItemPopupPagePayload.TYPE, Traffic.READ, Family.POPUP_PAGE,
        ChangeItemPopupPagePayload::menu, ChangeItemPopupPagePayload::operationId);
    public static final ParticipantRequestRoute<CloseItemPopupPayload> POPUP_CLOSE = menu(
        CloseItemPopupPayload.TYPE, Traffic.CONTROL, Family.POPUP_CLOSE, CloseItemPopupPayload::menu, CloseItemPopupPayload::operationId);
    public static final ParticipantRequestRoute<PopupActionPayload> POPUP_ACTION = menu(
        PopupActionPayload.TYPE, Traffic.PRIVATE, Family.POPUP_ACTION, PopupActionPayload::menu, PopupActionPayload::requestId);
    public static final ParticipantRequestRoute<InteractGroundItemPayload> GROUND_INTERACTION = match(
        InteractGroundItemPayload.TYPE, Traffic.PRIVATE, Family.GROUND_INTERACTION,
        InteractGroundItemPayload::matchId, InteractGroundItemPayload::operationId);
    public static final ParticipantRequestRoute<BeginItemThrowPayload> THROW_BEGIN = match(
        BeginItemThrowPayload.TYPE, Traffic.PRIVATE, Family.THROW_BEGIN, BeginItemThrowPayload::matchId, BeginItemThrowPayload::operationId);
    public static final ParticipantRequestRoute<FinishItemThrowPayload> THROW_FINISH = match(
        FinishItemThrowPayload.TYPE, Traffic.PRIVATE, Family.THROW_FINISH, FinishItemThrowPayload::matchId, FinishItemThrowPayload::operationId);
    public static final ParticipantRequestRoute<CancelItemThrowPayload> THROW_CANCEL = match(
        CancelItemThrowPayload.TYPE, Traffic.CONTROL, Family.THROW_CANCEL, CancelItemThrowPayload::matchId, CancelItemThrowPayload::operationId);
    public static final ParticipantRequestRoute<InventoryOutcomePayload> INVENTORY_OUTCOME = new ParticipantRequestRoute<>(
        InventoryOutcomePayload.TYPE, Traffic.CONTROL, Family.INVENTORY_OUTCOME, InventoryOutcomePayload::context,
        InventoryOutcomePayload::operationId);

    public static final List<ParticipantRequestRoute<?>> ROUTES = List.of(DOCUMENT_READ, DOCUMENT_EDIT, DOCUMENT_TEAR,
        SHOP_READ, SHOP_PURCHASE, SHOP_CANCEL, READY, CAMERA_CAPTURE, PHOTO_UPLOAD, PHOTO_STATUS, EXPOSURE_CANCEL, CAPTURE_CANCEL,
        INVENTORY_OPEN, INVENTORY_CANCEL, POPUP_OPEN, POPUP_PAGE, POPUP_CLOSE, POPUP_ACTION, GROUND_INTERACTION,
        THROW_BEGIN, THROW_FINISH, THROW_CANCEL, INVENTORY_OUTCOME, OBSERVER_INVENTORY_OPEN);

    private static <P extends CustomPacketPayload> ParticipantRequestRoute<P> match(CustomPacketPayload.Type<P> type, Traffic traffic,
            Family family, Function<P, UUID> match, Function<P, UUID> id) {
        return new ParticipantRequestRoute<>(type, traffic, family, payload -> new Context.Match(match.apply(payload)), id);
    }

    private static <P extends CustomPacketPayload> ParticipantRequestRoute<P> menu(CustomPacketPayload.Type<P> type, Traffic traffic,
            Family family, Function<P, InventoryMenuKey> menu, Function<P, UUID> id) {
        return new ParticipantRequestRoute<>(type, traffic, family, payload -> new Context.Menu(menu.apply(payload)), id);
    }

    // Receipt lookup precedes fresh-work admission, so this deliberately does not wrap register.
    public void registerReplayable(InventoryReplayableHandler<P> handler) {
        ServerPlayNetworking.registerGlobalReceiver(type, (payload, context) -> {
            var network = ServerRuntime.get(context.server()).participantNetwork();
            network.submitInventory(this, payload, context, handler);
        });
    }

    public static void registerInventoryOutcome() {
        ServerPlayNetworking.registerGlobalReceiver(INVENTORY_OUTCOME.type(), (payload, context) ->
            ServerRuntime.get(context.server()).participantNetwork().queryInventory(context.server(), context.player(), payload));
    }

    public void register(ServerPlayNetworking.PlayPayloadHandler<P> handler) {
        ServerPlayNetworking.registerGlobalReceiver(type, (payload, context) -> {
            var network = ServerRuntime.get(context.server()).participantNetwork();
            var decision = network.tryAdmit(context.server(), context.player(), traffic);
            if (decision instanceof AdmissionDecision.Admitted) {
                handler.receive(payload, context);
            } else if (decision instanceof AdmissionDecision.Deferred deferred && network.admitFeedback(context.server(), context.player())) {
                ServerPlayNetworking.send(context.player(), new RequestDeferredPayload(
                    family, contextKey.apply(payload), operationId.apply(payload), deferred.retryAfterTicks()));
            }
        });
    }
}
