package net.methanium.veiled.client;

import net.methanium.veiled.client.hosting.ClientHostedMapSelection;
import net.methanium.veiled.network.asset.AssetReceipt;
import net.methanium.veiled.network.payload.setup.map.SelectHostedMapPayload;
import net.methanium.veiled.network.payload.setup.map.SelectionLedgerPayload;
import net.methanium.veiled.client.network.ClientParticipantRequests;
import net.methanium.veiled.network.payload.gameplay.feedback.RequestDeferredPayload;
import net.methanium.veiled.network.payload.gameplay.feedback.RequestDeferredPayload.Family;
import net.methanium.veiled.server.item.inventory.*;

import net.methanium.veiled.client.cartography.*;
import net.methanium.veiled.client.editor.*;
import net.methanium.veiled.client.navigation.*;
import net.methanium.veiled.client.photography.*;
import net.methanium.veiled.client.session.*;
import net.methanium.veiled.client.setup.*;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.client.diagnostics.ClientDiagnostics;
import net.methanium.veiled.debug.client.DiagnosticFailurePoint;
import net.methanium.veiled.client.hud.ClientUiState;
import net.methanium.veiled.client.discord.VeiledDiscordPresence;
import net.methanium.veiled.client.screen.LiveVeiledScreen;
import net.methanium.veiled.network.payload.match.SessionEndedPayload;
import net.methanium.veiled.network.payload.gameplay.feedback.ActionResultPayload;
import net.minecraft.network.chat.Component;
import net.methanium.veiled.network.view.gameplay.PlayerGameView;
import net.methanium.veiled.network.payload.inventory.HandStatePayload;
import net.methanium.veiled.network.payload.match.SplashPayload;
import net.methanium.veiled.network.payload.setup.roster.RosterSetupPayload;
import net.minecraft.client.gui.screens.Screen;
import net.methanium.veiled.network.payload.gameplay.spatial.VoiceGainSnapshotPayload;
import net.methanium.veiled.infrastructure.voice.ClientVoiceGainState;

public final class VeiledClientNetworking {
    private VeiledClientNetworking() {}

    public static void register() {
        net.methanium.veiled.client.atmosphere.ClientLanternProxy.register();
        net.methanium.veiled.client.atmosphere.ClientLanternEmitters.register();
        net.methanium.veiled.client.atmosphere.scene.ClientOpticalCaptureHints.register();
        net.methanium.veiled.client.session.ClientPortalPages.register();
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(AssetReceipt.Marker.TYPE,
            (marker, context) -> context.responseSender().sendPacket(new AssetReceipt.Ack(marker.id())));
        net.methanium.veiled.client.setup.ClientLobbyActions.register();
        net.methanium.veiled.client.screen.setup.room.LobbyReleaseBrowserScreen.register();
        net.methanium.veiled.client.network.ClientGameplayOutbox.register();
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(
            net.methanium.veiled.network.payload.spatial.VoiceMixPayload.TYPE,
            (payload, context) -> net.methanium.veiled.client.voice.ClientVoiceMixState.receive(payload));
        net.methanium.veiled.client.observer.ObserverClientNetworking.register();
        registerRecapReceivers();
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(ClientUiRefresh::flush);
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(client -> ClientHostedMapSelection.get().retry());
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> ClientUiRefresh.clear());
        net.methanium.veiled.client.photography.ClientPhotoViewer.register();
        registerRoomReceiver(net.methanium.veiled.network.payload.setup.map.HostedMapProgressPayload.TYPE,(p,c) -> net.methanium.veiled.client.hosting.ClientHostedMapProgress.receive(p));
        registerRoomReceiver(net.methanium.veiled.network.payload.setup.map.PanoramaProtocol.Status.TYPE,(p,c) -> net.methanium.veiled.client.panorama.ClientPanoramas.status(p));
        registerRoomReceiver(net.methanium.veiled.network.payload.setup.map.PanoramaProtocol.Info.TYPE,(p,c) -> net.methanium.veiled.client.panorama.ClientPanoramas.info(p));
        registerRoomReceiver(net.methanium.veiled.network.payload.setup.map.PanoramaProtocol.Chunk.TYPE,(p,c) -> net.methanium.veiled.client.panorama.ClientPanoramas.chunk(p));
        registerRoomReceiver(SelectHostedMapPayload.Result.TYPE, (p, c) -> ClientHostedMapSelection.get().receive(p));
        registerRoomReceiver(SelectionLedgerPayload.Discovered.TYPE, (p, c) -> ClientHostedMapSelection.get().receive(p));
        registerRoomReceiver(SelectionLedgerPayload.RefreshResult.TYPE, (p, c) -> ClientHostedMapSelection.get().receive(p));
        registerRoomReceiver(net.methanium.veiled.network.payload.setup.room.SetLobbyParticipantStatePayload.Result.TYPE,
            (result, context) -> context.client().execute(() -> {
                var room = ClientRoomState.view();
                if (room == null || !room.roomEpoch().equals(result.roomEpoch())) return;
                net.methanium.veiled.client.hud.ClientUiState.showPopup(net.minecraft.network.chat.Component.translatable(
                    "screen.veiled.room.participation_result." + result.status().name().toLowerCase(java.util.Locale.ROOT)), 100);
            }));
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(RequestDeferredPayload.TYPE, (payload, context) -> {
            switch (payload.family()) {
                case PHOTO_UPLOAD, PHOTO_STATUS, EXPOSURE_CANCEL ->
                    net.methanium.veiled.client.photography.ClientCaptureOperations.deferred(payload);
                default -> ClientParticipantRequests.deferred(payload);
            }
        });
        registerRoomReceiver(net.methanium.veiled.network.payload.setup.room.RoomReadyResultPayload.TYPE,
            (p,c) -> c.client().execute(() -> {
                ClientParticipantRequests.completeReady(p.operationId());
                ClientRoomState.readyResult(p);
                if (c.client().gui.screen() instanceof net.methanium.veiled.client.screen.LiveVeiledScreen screen) screen.refreshFromView();
            }));
        registerRoomReceiver(net.methanium.veiled.network.payload.match.StartMatchResultPayload.TYPE,
            (p, c) -> c.client().execute(() -> net.methanium.veiled.client.screen.setup.dashboard.SetupDashboardModel.startResult(p.result())));
        registerRoomReceiver(net.methanium.veiled.network.payload.setup.snapshot.SetupPreviewProtocol.Result.TYPE,
            (p, c) -> net.methanium.veiled.client.screen.setup.dashboard.SetupDashboardModel.receive(p));
        ClientCartographyCatalogueState.register();
        registerRoomReceiver(net.methanium.veiled.network.payload.setup.room.RoomRosterPayload.Page.TYPE,
            (payload, context) -> ClientRoomState.receiveRoster(payload));
        registerRoomReceiver(net.methanium.veiled.network.payload.setup.snapshot.SetupApplyResultPayload.TYPE, (payload, context) -> {
            ClientSetupOperations.receive(payload);
            if (context.client().gui.screen() instanceof net.methanium.veiled.client.screen.setup.settings.GameSettingsViewConsumer consumer)
                consumer.refreshFromGameSettings();
        });
        registerRoomReceiver(net.methanium.veiled.network.payload.setup.room.RoomViewPayload.TYPE, (payload, context) -> {
            if (ClientRoomState.update(payload.view(), context.player().getUUID())) {
                ClientRoomSession.accept(payload.view());
                ClientHostedMapSelection.get().reconcile();
                net.methanium.veiled.client.hosting.ClientHostedMapProgress.reconcile();
                net.methanium.veiled.client.panorama.ClientPanoramas.roomAccepted();
                net.methanium.veiled.client.screen.setup.room.RoomNavigation.surfaceChanged();
                if (ClientBookReferenceState.missingDocuments()) ClientPlayNetworking.send(
                    new net.methanium.veiled.network.payload.documents.RequestPublicReferencesPayload(payload.view().roomEpoch()));
            }
        });
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(
            net.methanium.veiled.network.payload.gameplay.spatial.PortalInteractionSnapshotPayload.TYPE,
            (payload, context) -> context.client().execute(() -> ClientPortalPolicyState.receive(payload)));
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(
            net.methanium.veiled.network.payload.inventory.CameraAttachmentInfoPayload.TYPE,
            (payload, context) -> context.client().execute(() ->
                net.methanium.veiled.client.screen.inventory.ItemPopupRenderer.updateCameraInfo(payload)));
        registerRoomReceiver(net.methanium.veiled.network.payload.inventory.PopupStatePayload.TYPE, (payload, context) -> {
            if (context.client().player == null
                    || !(context.client().player.containerMenu instanceof net.methanium.veiled.server.item.inventory.VeiledInventoryMenu menu)
                    || !menu.matches(payload.menu()) || ClientGameState.view() == null
                    || !payload.menu().matchId().equals(ClientGameState.view().matchId())
                    || payload.generation() < menu.popupGeneration()) return;
            boolean contextChanged = !java.util.Objects.equals(menu.popupSessionId(), payload.popupSessionId())
                || !java.util.Objects.equals(menu.popupSourceItemId(), payload.sourceItemId());
            boolean generationChanged = payload.generation() != menu.popupGeneration();
            menu.setPopupState(payload);
            if (context.client().gui.screen() instanceof net.methanium.veiled.client.screen.inventory.VeiledScreen screen) {
                screen.popupStateChanged(contextChanged, generationChanged);
            }
        });
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(
            net.methanium.veiled.network.payload.inventory.InventoryOperationResultPayload.TYPE,
            (payload, context) -> ClientParticipantRequests.result(payload));
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(net.methanium.veiled.network.payload.inventory.ItemPopupFeedbackPayload.TYPE,
            (payload, context) -> context.client().execute(() -> {
                var player = context.client().player;
                if (player == null
                        || !(player.containerMenu instanceof net.methanium.veiled.server.item.inventory.VeiledInventoryMenu menu)
                        || menu.containerId != payload.containerId()) return;
                if (context.client().gui.screen() instanceof net.methanium.veiled.client.screen.inventory.VeiledScreen screen) {
                    screen.popupRejected(payload.popupSessionId(), payload.generation(), payload.translationKey());
                }
            }));
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(net.methanium.veiled.network.payload.gameplay.feedback.FingerprintResultPayload.TYPE,
            (payload, context) -> context.client().execute(() -> {
                var view = ClientGameState.view();
                if (view == null || !view.matchId().equals(payload.matchId()) || context.client().player == null) return;
                String names = payload.holders().stream().map(id -> view.players().stream()
                    .filter(candidate -> candidate.id().equals(id)).map(net.methanium.veiled.network.view.gameplay.publicview.PlayerPublicView::name)
                    .findFirst().orElse(id.toString())).collect(java.util.stream.Collectors.joining(", "));
                context.client().player.sendSystemMessage(net.minecraft.network.chat.Component.translatable(
                    "message.veiled.fingerprint.results", names.isEmpty()
                        ? net.minecraft.network.chat.Component.translatable("message.veiled.fingerprint.none")
                        : net.minecraft.network.chat.Component.literal(names)));
            }));
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(net.methanium.veiled.network.payload.photography.OpenCameraPayload.TYPE,
            (payload, context) -> context.client().execute(() -> {
                var view = ClientGameState.view();
                if (view == null || !view.matchId().equals(payload.matchId())) return;
                CameraViewfinderState.configure(payload);
            }));
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(net.methanium.veiled.network.payload.photography.CameraExposurePayload.TYPE,
            (payload, context) -> context.client().execute(() -> {
                ClientParticipantRequests.complete(payload.matchId(), payload.requestId(), Family.CAMERA_CAPTURE, Family.CAPTURE_CANCEL);
                CameraViewfinderState.exposureGranted(payload);
            }));
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(net.methanium.veiled.network.payload.photography.CameraCaptureRejectedPayload.TYPE,
            (payload, context) -> context.client().execute(() -> {
                ClientParticipantRequests.complete(payload.matchId(), payload.requestId(), Family.CAMERA_CAPTURE, Family.CAPTURE_CANCEL);
                CameraViewfinderState.captureRejected(payload);
            }));
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(net.methanium.veiled.network.payload.photography.PhotographResultPayload.TYPE,
            (payload, context) -> context.client().execute(() -> {
                var receipt = net.methanium.veiled.client.photography.ClientCaptureOperations.receive(payload);
                CameraViewfinderState.photographResult(payload);
                if (receipt == net.methanium.veiled.client.photography.ClientCaptureOperations.Receipt.PROCESSING_FIRST
                        || receipt == net.methanium.veiled.client.photography.ClientCaptureOperations.Receipt.TERMINAL_FIRST) {
                    ClientPhotographCapture.viewClientMessage(payload.message());
                }
            }));
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(net.methanium.veiled.network.payload.photography.PhotographViewPayload.TYPE,
            (payload, context) -> net.methanium.veiled.client.photography.ClientPhotoViewer.receive(context.client(), payload));
        net.methanium.veiled.client.document.ClientPhysicalDocumentSession.register();
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(
            net.methanium.veiled.network.payload.documents.PhysicalDocumentReadResultPayload.TYPE,
            (payload, context) -> net.methanium.veiled.client.document.ClientPhysicalDocumentSession.receive(context.client(), payload));
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(net.methanium.veiled.network.payload.documents.DocumentViewPayload.TYPE,
            (payload, context) -> {
                ClientParticipantRequests.complete(payload.matchId(), payload.requestId(),
                    Family.DOCUMENT_READ, Family.DOCUMENT_EDIT, Family.DOCUMENT_TEAR);
                net.methanium.veiled.client.notebook.ClientNotebookSession.receive(context.client(), payload);
            });
        registerRoomReceiver(net.methanium.veiled.network.payload.gameplay.shop.ShopViewPayload.TYPE,
            (payload, context) -> {
                if (!receivesShopOutput(payload.matchId())) return;
                var room = ClientRoomState.view();
                if (ClientAudienceState.observing() || room != null && (room.surface() != net.methanium.veiled.network.view.gameplay.publicview.PlayerSurface.ACTIVE_PARTICIPANT
                        || !java.util.Objects.equals(room.matchId(), payload.matchId()))) return;
                ClientParticipantRequests.complete(payload.matchId(), payload.openRequestId(), Family.SHOP_READ);
                if (!ClientShopState.update(payload)) return;
                net.methanium.veiled.client.diagnostics.ClientUiOpening.accepted("shop");
                if (context.client().gui.screen() instanceof net.methanium.veiled.client.screen.ShopScreen screen) {
                    screen.refresh();
                }
            });
        registerRoomReceiver(net.methanium.veiled.network.payload.gameplay.shop.ShopOrderResultPayload.TYPE,
            (payload, context) -> {
                if (!receivesShopOutput(payload.matchId())) return;
                ClientParticipantRequests.complete(payload.matchId(), payload.requestId(), Family.SHOP_PURCHASE, Family.SHOP_CANCEL);
                ClientShopState.completeRequest(payload.requestId());
                if (payload.code() != net.methanium.veiled.network.payload.gameplay.shop.ShopResultCode.ACCEPTED
                        && payload.code() != net.methanium.veiled.network.payload.gameplay.shop.ShopResultCode.CANCELLED
                        && payload.code() != net.methanium.veiled.network.payload.gameplay.shop.ShopResultCode.REFUNDED) {
                    net.methanium.veiled.client.hud.ClientUiState.showPopup(
                        Component.translatable("screen.veiled.shop.result." + payload.code().name().toLowerCase(java.util.Locale.ROOT)), 80);
                }
                if (context.client().gui.screen() instanceof net.methanium.veiled.client.screen.ShopScreen screen) screen.refresh();
            });
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(net.methanium.veiled.network.payload.gameplay.shop.ShopNotificationPayload.TYPE,
            (payload, context) -> {
                if (!receivesShopOutput(payload.matchId())) return;
                if (!ClientShopState.receiveNotification(payload.matchId(), payload.orderId(), payload.event())) return;
                Component product = Component.translatable("item." + payload.definitionId().replace(':', '.'));
                net.methanium.veiled.client.hud.ClientUiState.showPopup(Component.translatable(
                    "screen.veiled.shop.event." + payload.event(), product, payload.amount()), 100);
            });
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(net.methanium.veiled.network.payload.gameplay.spatial.LocatorPresentationPayload.TYPE,
            (payload, context) -> context.client().execute(() ->
                net.methanium.veiled.client.locator.ClientLocatorBarState.receive(payload)));
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(net.methanium.veiled.network.payload.match.MatchClockPayload.TYPE,
            net.methanium.veiled.debug.performance.PerformanceStage.CLIENT_CLOCK_APPLY,
            (payload, context) -> context.client().execute(() -> {
                ClientAudienceState.receive(payload.view());
                boolean received = ClientGameState.receive(payload.view());
                recordViewResult(received);
            }));
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(net.methanium.veiled.network.payload.match.LobbyPresencePayload.TYPE,
            (payload, context) -> context.client().execute(() -> VeiledDiscordPresence.onLobbyCount(payload.waitingPlayers())));
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(net.methanium.veiled.network.payload.match.PlayerPresenceSnapshotPayload.TYPE,
            (payload, context) -> context.client().execute(() -> ClientAudienceState.receive(payload)));
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(net.methanium.veiled.network.payload.match.ObserverMatchViewPayload.TYPE,
            (payload, context) -> context.client().execute(() -> ClientAudienceState.receive(payload.view())));
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(net.methanium.veiled.network.payload.gameplay.feedback.InteractionFeedbackPayload.TYPE,
            (payload, context) -> context.client().execute(() -> ClientUiState.receiveInteractionFeedback(payload)));
        ClientDoorKnocking.register();
        net.methanium.veiled.client.history.ClientMatchHistory.register();
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(net.methanium.veiled.network.payload.match.PublicMatchViewPayload.TYPE,
            net.methanium.veiled.debug.performance.PerformanceStage.CLIENT_PUBLIC_VIEW_APPLY,
            (payload, context) -> context.client().execute(() -> {
                var previous = ClientGameState.view();
                boolean received = ClientGameState.receive(payload.view());
                recordViewResult(received);
                if (received) {
                    VeiledDiscordPresence.onGameView(ClientGameState.view());
                }
            }));
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(net.methanium.veiled.network.payload.match.PrivatePlayerViewPayload.TYPE,
            net.methanium.veiled.debug.performance.PerformanceStage.CLIENT_PRIVATE_VIEW_APPLY,
            (payload, context) -> context.client().execute(() -> {
                var previous = ClientGameState.view();
                boolean received = ClientGameState.receive(payload.view(), context.player().getUUID());
                recordViewResult(received);
                if (received) {
                    VeiledDiscordPresence.onGameView(ClientGameState.view());
                }
            }));
        registerRoomReceiver(net.methanium.veiled.network.payload.setup.room.LobbySetupAccessPayload.TYPE,
            (payload, context) -> context.client().execute(() -> {
                ClientInventoryPolicyState.update(payload.inventoryRestricted());
                var room = ClientRoomState.view();
                if (room != null && room.mode() == net.methanium.veiled.network.view.setup.room.WaitingMode.PRIVATE_ROOM) return;
                ClientLobbySetupAccessState.update(payload.allowed());
                if (!payload.inventoryRestricted() && context.client().gui.screen()
                        instanceof net.methanium.veiled.client.screen.inventory.VeiledScreen) context.client().gui.setScreen(null);
                if (!payload.allowed() && net.methanium.veiled.client.screen.setup.room.RoomNavigation.isSetupScreen(context.client().gui.screen()))
                    context.client().gui.setScreen(null);
            }));
        registerRoomReceiver(net.methanium.veiled.network.payload.setup.snapshot.MatchSetupPayload.TYPE, (payload, context) -> {
            if (payload.open()) ClientSetupDelivery.open(context.client(), ClientSetupDelivery.Destination.DASHBOARD, payload.view().revision());
        });
        registerRoomReceiver(net.methanium.veiled.network.payload.setup.snapshot.SetupSnapshotPayload.TYPE,
            (payload, context) -> ClientSetupDelivery.snapshot(context.client(), payload));
        registerRoomReceiver(net.methanium.veiled.network.payload.setup.snapshot.SetupSnapshotFailurePayload.TYPE,
            (payload, context) -> ClientSetupRecovery.failed(payload));
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(VoiceGainSnapshotPayload.TYPE,
            (payload, context) -> context.client().execute(() -> ClientVoiceGainState.replace(payload.gains())));
        registerRoomReceiver(net.methanium.veiled.network.payload.documents.BookReferencePayload.TYPE,
            (payload, context) -> {
                long generation = ClientRoomState.generation();
                context.client().execute(() -> {
                    if (generation != ClientRoomState.generation()) return;
                    boolean changed = ClientBookReferenceState.update(payload);
                    if (!changed) return;
                    net.methanium.veiled.client.screen.book.workspace.ClientLetterInbox.referencesChanged();
                    net.methanium.veiled.client.diagnostics.ClientUiOpening.accepted("book");
                    ClientUiRefresh.request(context.client(), java.util.Set.of(UiDomain.REFERENCE));
                });
            });
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(net.methanium.veiled.network.payload.cartography.PathSourceProtocol.Page.TYPE,
            (payload, context) -> net.methanium.veiled.client.editor.navigation.ClientPathSource.accept(payload));
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(net.methanium.veiled.network.payload.cartography.PathEditProtocol.Ack.TYPE,
            (payload, context) -> context.client().execute(() -> net.methanium.veiled.client.editor.navigation.PathEditorTool.acknowledge(payload)));
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(net.methanium.veiled.network.payload.cartography.PathSourceWindowProtocol.Page.TYPE,
            (payload, context) -> net.methanium.veiled.client.editor.navigation.ClientPathSource.accept(payload));
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(net.methanium.veiled.network.payload.cartography.AuthoredPathWindowProtocol.Page.TYPE,
            (payload, context) -> net.methanium.veiled.client.editor.navigation.ClientPathSource.accept(payload));
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(net.methanium.veiled.network.payload.cartography.PathPreviewProtocol.Page.TYPE,
            (payload, context) -> net.methanium.veiled.client.editor.navigation.PathEditorTool.installPreviewPage(payload));
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(net.methanium.veiled.network.payload.cartography.MapEditorPathPreviewPayload.TYPE,
            (payload, context) -> net.methanium.veiled.client.editor.navigation.PathEditorTool.installPreview(payload));
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(net.methanium.veiled.network.payload.cartography.MapEditorIssuePagePayload.TYPE,
            (payload, context) -> ClientMapEditorState.acceptIssuePage(payload));
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(net.methanium.veiled.network.payload.cartography.MapEditorViewPayload.TYPE,
            (payload, context) -> ClientMapEditorState.update(payload.view()));
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(net.methanium.veiled.network.payload.cartography.MapEditorSaveProgressPayload.TYPE,
            (payload, context) -> ClientMapEditorState.acceptSaveProgress(payload.sessionId(), payload.progress()));
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(net.methanium.veiled.network.payload.cartography.MapEditorClosedPayload.TYPE,
            (payload, context) -> ClientMapEditorState.close(payload.sessionId()));
        registerRoomReceiver(net.methanium.veiled.network.payload.setup.settings.GameSettingsPayload.TYPE, (payload, context) -> {
            if (payload.open()) ClientSetupDelivery.open(context.client(), ClientSetupDelivery.Destination.SETTINGS, payload.view().revision());
        });
        registerRoomReceiver(RosterSetupPayload.TYPE, (payload, context) -> {
            if (payload.open()) ClientSetupDelivery.open(context.client(), ClientSetupDelivery.Destination.ROSTER, payload.view().revision());
        });
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(
            HandStatePayload.TYPE,
            (payload, context) -> context.client().execute(() ->
                ClientHandState.set(payload.playerId(), payload.state())
            )
        );
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(net.methanium.veiled.network.payload.gameplay.spatial.NavigationRoutePayload.TYPE,
            (payload, context) -> context.client().execute(() -> NavigationPathRenderer.update(payload)));
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(
            SessionEndedPayload.TYPE,
            (payload, context) -> context.client().execute(() ->
                ClientMatchEndReconciler.end(payload.matchId(), context.client()))
        );
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(
            net.methanium.veiled.network.payload.match.MatchLifecyclePayload.TYPE,
            (payload, context) -> context.client().execute(() -> {
                if (!ClientMatchLifecycleState.update(payload)) return;
                if (payload.lifecycle() == net.methanium.veiled.network.payload.match.MatchClientLifecycle.GAME_END)
                    net.methanium.veiled.client.session.ClientFeatureLifecycles.matchEnding(payload.matchId());
                if (payload.lifecycle() == net.methanium.veiled.network.payload.match.MatchClientLifecycle.RETURNING_TO_LOBBY)
                    net.methanium.veiled.client.session.ClientFeatureLifecycles.returningToLobby(payload.matchId());
                net.methanium.veiled.client.recap.ClientMatchRecapStore.lifecycleAccepted(payload);
                if (payload.lifecycle() != net.methanium.veiled.network.payload.match.MatchClientLifecycle.WAITING) return;
                java.util.UUID matchId = payload.matchId();
                if (matchId.equals(new java.util.UUID(0, 0))) return;
                ClientMatchEndReconciler.end(matchId, context.client());
            })
        );
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(
            ActionResultPayload.TYPE,
            (payload, context) -> context.client().execute(() -> {
                if (payload.success() && payload.action().equals("start_match")
                        && context.client().gui.screen() instanceof net.methanium.veiled.client.screen.setup.dashboard.MatchSetupOwnedScreen) {
                    context.client().gui.setScreen(null);
                }
                if (!payload.success()) {
                    if (payload.action().equals("map_editor_action")) ClientMapEditorState.rejectCartographyEdit();
                    if (payload.action().equals("start_match") && context.client().gui.screen()
                            instanceof net.methanium.veiled.client.screen.setup.dashboard.SetupDashboardScreen setup) setup.startRejected();
                    var details = new java.util.ArrayList<Component>();
                    for (var issue : payload.details()) {
                        details.add(diagnosticText(issue.translationKey(), issue.arguments()));
                        if (!issue.path().isBlank()) details.add(Component.literal(issue.path()));
                        if (issue.location() != null) details.add(Component.translatable("hud.veiled.notification.location",
                            issue.location().x(), issue.location().y(), issue.location().z()));
                    }
                    if (!isPhotographyAction(payload.action())) {
                        ClientUiState.showError(payload.action(), diagnosticText(payload.operationKey(), payload.operationArguments()),
                            diagnosticText(payload.messageKey(), payload.arguments()), details);
                    }
                    if (context.client().gui.screen() instanceof LiveVeiledScreen live) live.actionRejected(payload.action());
                    var view = ClientGameState.view();
                    if (!isPhotographyAction(payload.action()) && context.client().gui.screen() == null
                            && (view == null || view.vote() == null)
                            && !ClientNightInput.from(view).pending()) {
                        context.client().gui.setScreen(new net.methanium.veiled.client.screen.VeiledErrorScreen(null));
                    }
                }
            })
        );
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(SplashPayload.TYPE, (payload, context) ->
            context.client().execute(() -> ClientUiState.receiveSplash(payload)));
    }

    private static void registerRecapReceivers() {
        registerRoomReceiver(net.methanium.veiled.network.recap.MatchEndContentPayload.TYPE,
            (payload, context) -> net.methanium.veiled.client.recap.ending.ClientMatchEndState.content(payload));
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(client ->
            net.methanium.veiled.client.recap.ending.ClientMatchEndState.tick());
        registerRoomReceiver(net.methanium.veiled.network.recap.MatchEndPayload.TYPE,
            (payload, context) -> net.methanium.veiled.client.recap.ending.ClientMatchEndState.receive(payload));
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(client ->
            net.methanium.veiled.client.recap.ClientMatchRecapStore.tick());
        registerRoomReceiver(net.methanium.veiled.network.recap.RecapAvailablePayload.TYPE,
            (payload, context) -> net.methanium.veiled.client.recap.ClientMatchRecapStore.available(payload));
        registerRoomReceiver(net.methanium.veiled.network.recap.RecapManifestPayload.TYPE,
            (payload, context) -> net.methanium.veiled.client.recap.ClientMatchRecapStore.manifest(payload));
        registerRoomReceiver(net.methanium.veiled.network.recap.RecapFragmentPayload.TYPE,
            (payload, context) -> net.methanium.veiled.client.recap.ClientMatchRecapStore.fragment(payload));
        registerRoomReceiver(net.methanium.veiled.network.recap.RecapArchiveManifestPayload.TYPE,
            (payload, context) -> net.methanium.veiled.client.recap.ClientMatchRecapStore.archiveManifest(payload));
        registerRoomReceiver(net.methanium.veiled.network.recap.RecapArchivePagePayload.TYPE,
            (payload, context) -> net.methanium.veiled.client.recap.ClientMatchRecapStore.archivePage(payload));
        registerRoomReceiver(net.methanium.veiled.network.recap.RecapUnavailablePayload.TYPE,
            (payload, context) -> net.methanium.veiled.client.recap.ClientMatchRecapStore.unavailable(payload));
    }

    private static Component diagnosticText(String key, java.util.List<String> arguments) {
        return Component.translatableWithFallback(key,
            Component.translatable("error.veiled.operation_failed").getString(), arguments.toArray());
    }

    private static boolean receivesShopOutput(java.util.UUID matchId) {
        var current = ClientGameState.view();
        return current != null && current.matchId().equals(matchId);
    }

    private static <T extends net.minecraft.network.protocol.common.custom.CustomPacketPayload> void registerRoomReceiver(
            net.minecraft.network.protocol.common.custom.CustomPacketPayload.Type<T> type,
            ClientPlayNetworking.PlayPayloadHandler<T> receiver) {
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(type, net.methanium.veiled.debug.performance.PerformanceStage.CLIENT_ROOM_PACKET_APPLY, receiver);
    }

    private static void recordViewResult(boolean published) {
        net.methanium.veiled.client.network.ClientPayloadDispatch.count(published ? net.methanium.veiled.debug.performance.PerformanceCounter.CLIENT_MATCH_VIEWS_PUBLISHED
            : net.methanium.veiled.debug.performance.PerformanceCounter.CLIENT_MATCH_VIEWS_RETAINED_OR_REJECTED);
    }

    private static boolean isPhotographyAction(String action) {
        return switch (action) {
            case "camera_open", "camera_capture", "upload_photograph", "cancel_camera_capture",
                 "cancel_camera_exposure", "view_photograph" -> true;
            default -> false;
        };
    }
}
