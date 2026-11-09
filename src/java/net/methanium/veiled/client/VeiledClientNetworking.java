package net.methanium.veiled.client;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.client.diagnostics.ClientDiagnostics;
import net.methanium.veiled.debug.client.DiagnosticFailurePoint;
import net.methanium.veiled.client.hud.ClientUiState;
import net.methanium.veiled.client.discord.VeiledDiscordPresence;
import net.methanium.veiled.client.screen.LiveVeiledScreen;
import net.methanium.veiled.network.payload.match.SessionEndedPayload;
import net.methanium.veiled.network.payload.gameplay.ActionResultPayload;
import net.minecraft.network.chat.Component;
import net.methanium.veiled.network.view.PlayerGameView;
import net.methanium.veiled.network.payload.inventory.HandStatePayload;
import net.methanium.veiled.network.payload.match.SplashPayload;
import net.methanium.veiled.network.payload.setup.RosterSetupPayload;
import net.methanium.veiled.client.screen.RosterSetupScreen;
import net.methanium.veiled.client.screen.RoleInfoScreen;
import net.minecraft.client.gui.screens.Screen;
import net.methanium.veiled.network.payload.gameplay.VoiceGainSnapshotPayload;
import net.methanium.veiled.voice.ClientVoiceGainState;

public final class VeiledClientNetworking {
    private VeiledClientNetworking() {}

    public static void register() {
        registerRoomReceiver(net.methanium.veiled.network.payload.setup.HostedMapProgressPayload.TYPE,(p,c) -> net.methanium.veiled.client.hosting.ClientHostedMapProgress.receive(p));
        registerRoomReceiver(net.methanium.veiled.network.payload.setup.PanoramaProtocol.Status.TYPE,(p,c) -> net.methanium.veiled.client.panorama.ClientPanoramas.status(p));
        registerRoomReceiver(net.methanium.veiled.network.payload.setup.PanoramaProtocol.Info.TYPE,(p,c) -> net.methanium.veiled.client.panorama.ClientPanoramas.info(p));
        registerRoomReceiver(net.methanium.veiled.network.payload.setup.PanoramaProtocol.Chunk.TYPE,(p,c) -> net.methanium.veiled.client.panorama.ClientPanoramas.chunk(p));
        registerRoomReceiver(net.methanium.veiled.network.payload.setup.SelectHostedMapPayload.Result.TYPE,
            (p, c) -> c.client().execute(() -> {
                var room = ClientRoomState.view();
                if (room == null || !room.roomEpoch().equals(p.result().roomEpoch())) return;
                if (c.client().gui.screen() instanceof net.methanium.veiled.client.hosting.HostCatalogueScreen screen)
                    screen.selectionResult(p.result());
                else if (!p.result().errorKey().isEmpty()) net.methanium.veiled.client.hud.ClientUiState.showPopup(
                    Component.translatable(p.result().errorKey()), 100);
            }));
        registerRoomReceiver(net.methanium.veiled.network.payload.setup.RoomReadyResultPayload.TYPE,
            (p,c) -> c.client().execute(() -> {
                ClientRoomState.readyResult(p);
                if (c.client().gui.screen() instanceof net.methanium.veiled.client.screen.LiveVeiledScreen screen) screen.refreshFromView();
            }));
        registerRoomReceiver(net.methanium.veiled.network.payload.match.StartMatchResultPayload.TYPE,
            (p, c) -> c.client().execute(() -> net.methanium.veiled.client.screen.SetupDashboardModel.startResult(p.result())));
        registerRoomReceiver(net.methanium.veiled.network.payload.setup.SetupPreviewProtocol.Result.TYPE,
            (p, c) -> c.client().execute(() -> net.methanium.veiled.client.screen.SetupDashboardModel.receive(p)));
        ClientCartographyCatalogueState.register();
        registerRoomReceiver(net.methanium.veiled.network.payload.setup.SetupApplyResultPayload.TYPE,
            (payload, context) -> {
                long generation = ClientRoomState.generation();
                context.client().execute(() -> {
                    if (generation != ClientRoomState.generation()) return;
                    ClientSetupOperations.receive(payload);
                    if (context.client().gui.screen() instanceof net.methanium.veiled.client.screen.GameSettingsViewConsumer consumer)
                        consumer.refreshFromGameSettings();
                });
            });
        registerRoomReceiver(net.methanium.veiled.network.payload.setup.RoomViewPayload.TYPE,
            (payload, context) -> {
                long generation = ClientRoomState.generation();
                context.client().execute(() -> {
                    if (generation != ClientRoomState.generation()) return;
                    if (ClientRoomState.update(payload.view())) {
                        ClientRoomSession.accept(payload.view());
                        net.methanium.veiled.client.panorama.ClientPanoramas.roomAccepted();
                        net.methanium.veiled.client.screen.RoomNavigation.surfaceChanged();
                        if (ClientBookReferenceState.missingDocuments()) ClientPlayNetworking.send(
                            new net.methanium.veiled.network.payload.documents.RequestPublicReferencesPayload(payload.view().roomEpoch()));
                    }
                });
            });
        ClientPlayNetworking.registerGlobalReceiver(
            net.methanium.veiled.network.payload.gameplay.PortalInteractionSnapshotPayload.TYPE,
            (payload, context) -> context.client().execute(() -> ClientPortalPolicyState.receive(payload)));
        ClientPlayNetworking.registerGlobalReceiver(
            net.methanium.veiled.network.payload.inventory.CameraAttachmentInfoPayload.TYPE,
            (payload, context) -> context.client().execute(() ->
                net.methanium.veiled.client.screen.ItemPopupRenderer.updateCameraInfo(payload)));
        ClientPlayNetworking.registerGlobalReceiver(net.methanium.veiled.network.payload.inventory.PopupStatePayload.TYPE,
            (payload, context) -> context.client().execute(() -> {
                if (context.client().player == null
                        || !(context.client().player.containerMenu instanceof net.methanium.veiled.server.item.VeiledInventoryMenu menu)
                        || menu.containerId != payload.containerId() || payload.generation() < menu.popupGeneration()) return;
                menu.setPopupState(payload);
                if (context.client().gui.screen() instanceof net.methanium.veiled.client.screen.VeiledScreen screen) {
                    screen.popupStateChanged();
                }
            }));
        ClientPlayNetworking.registerGlobalReceiver(net.methanium.veiled.network.payload.inventory.ItemPopupFeedbackPayload.TYPE,
            (payload, context) -> context.client().execute(() -> {
                var player = context.client().player;
                if (player == null
                        || !(player.containerMenu instanceof net.methanium.veiled.server.item.VeiledInventoryMenu menu)
                        || menu.containerId != payload.containerId()) return;
                if (context.client().gui.screen() instanceof net.methanium.veiled.client.screen.VeiledScreen screen) {
                    screen.popupRejected(payload.popupSessionId(), payload.generation(), payload.translationKey());
                }
            }));
        ClientPlayNetworking.registerGlobalReceiver(net.methanium.veiled.network.payload.gameplay.FingerprintResultPayload.TYPE,
            (payload, context) -> context.client().execute(() -> {
                var view = ClientGameState.view();
                if (view == null || !view.matchId().equals(payload.matchId()) || context.client().player == null) return;
                String names = payload.holders().stream().map(id -> view.players().stream()
                    .filter(candidate -> candidate.id().equals(id)).map(net.methanium.veiled.network.view.PlayerPublicView::name)
                    .findFirst().orElse(id.toString())).collect(java.util.stream.Collectors.joining(", "));
                context.client().player.sendSystemMessage(net.minecraft.network.chat.Component.translatable(
                    "message.veiled.fingerprint.results", names.isEmpty()
                        ? net.minecraft.network.chat.Component.translatable("message.veiled.fingerprint.none")
                        : net.minecraft.network.chat.Component.literal(names)));
            }));
        ClientPlayNetworking.registerGlobalReceiver(net.methanium.veiled.network.payload.photography.OpenCameraPayload.TYPE,
            (payload, context) -> context.client().execute(() -> {
                var view = ClientGameState.view();
                if (view == null || !view.matchId().equals(payload.matchId())) return;
                CameraViewfinderState.configure(payload);
            }));
        ClientPlayNetworking.registerGlobalReceiver(net.methanium.veiled.network.payload.photography.CameraExposurePayload.TYPE,
            (payload, context) -> context.client().execute(() -> {
                CameraViewfinderState.exposureGranted(payload);
            }));
        ClientPlayNetworking.registerGlobalReceiver(net.methanium.veiled.network.payload.photography.CameraCaptureRejectedPayload.TYPE,
            (payload, context) -> context.client().execute(() -> CameraViewfinderState.captureRejected(payload)));
        ClientPlayNetworking.registerGlobalReceiver(net.methanium.veiled.network.payload.photography.PhotographResultPayload.TYPE,
            (payload, context) -> context.client().execute(() -> {
                var receipt = net.methanium.veiled.client.photography.ClientCaptureOperations.receive(payload);
                CameraViewfinderState.photographResult(payload);
                if (receipt == net.methanium.veiled.client.photography.ClientCaptureOperations.Receipt.PROCESSING_FIRST
                        || receipt == net.methanium.veiled.client.photography.ClientCaptureOperations.Receipt.TERMINAL_FIRST) {
                    ClientPhotographCapture.viewClientMessage(payload.message());
                }
            }));
        ClientPlayNetworking.registerGlobalReceiver(net.methanium.veiled.network.payload.photography.PhotographViewPayload.TYPE,
            (payload, context) -> context.client().execute(() -> {
                var view = ClientGameState.view();
                if (view == null || !view.matchId().equals(payload.matchId())) {
                    net.methanium.veiled.Veiled.LOGGER.warn(
                        "Rejected photograph view payload: item={}, payloadMatch={}, clientMatch={}",
                        payload.photoId(), payload.matchId(), view == null ? null : view.matchId());
                    return;
                }
                try {
                    context.client().gui.setScreen(new net.methanium.veiled.client.screen.PhotographScreen(payload));
                } catch (java.io.IOException | RuntimeException failure) {
                    net.methanium.veiled.Veiled.LOGGER.error("Photograph viewer failed: item={}, bytes={}",
                        payload.photoId(), payload.jpeg().length, failure);
                    ClientDiagnostics.error(DiagnosticFailurePoint.PHOTO_VIEWER, failure);
                    net.methanium.veiled.client.ClientPhotographCapture.viewClientMessage("message.veiled.photograph.view_failed");
                }
            }));
        ClientPlayNetworking.registerGlobalReceiver(net.methanium.veiled.network.payload.documents.DocumentViewPayload.TYPE,
            (payload, context) -> context.client().execute(() -> {
                var view = ClientGameState.view();
                if (view == null || !view.matchId().equals(payload.matchId())) return;
                if (context.client().gui.screen() instanceof net.methanium.veiled.client.screen.NotebookScreen screen) {
                    screen.update(payload);
                } else {
                    context.client().gui.setScreen(new net.methanium.veiled.client.screen.NotebookScreen(payload));
                }
            }));
        ClientPlayNetworking.registerGlobalReceiver(net.methanium.veiled.network.payload.gameplay.ShopViewPayload.TYPE,
            (payload, context) -> context.client().execute(() -> {
                var current = ClientGameState.view();
                if (current == null || !current.matchId().equals(payload.matchId())) return;
                if (!ClientShopState.update(payload)) return;
                if (context.client().gui.screen() instanceof net.methanium.veiled.client.screen.ShopScreen screen) {
                    screen.refresh();
                } else if (ClientShopState.consumeOpen(payload.matchId(), payload.openRequestId())
                        && context.client().gui.screen() == null) {
                    context.client().gui.setScreen(new net.methanium.veiled.client.screen.ShopScreen());
                }
            }));
        ClientPlayNetworking.registerGlobalReceiver(net.methanium.veiled.network.payload.gameplay.ShopOrderResultPayload.TYPE,
            (payload, context) -> context.client().execute(() -> {
                var current = ClientGameState.view();
                if (current == null || !current.matchId().equals(payload.matchId())) return;
                ClientShopState.completeRequest(payload.requestId());
                if (payload.code() != net.methanium.veiled.network.payload.gameplay.ShopResultCode.ACCEPTED
                        && payload.code() != net.methanium.veiled.network.payload.gameplay.ShopResultCode.CANCELLED
                        && payload.code() != net.methanium.veiled.network.payload.gameplay.ShopResultCode.REFUNDED) {
                    net.methanium.veiled.client.hud.ClientUiState.showPopup(
                        Component.translatable("screen.veiled.shop.result." + payload.code().name().toLowerCase(java.util.Locale.ROOT)), 80);
                }
                if (context.client().gui.screen() instanceof net.methanium.veiled.client.screen.ShopScreen screen) screen.refresh();
            }));
        ClientPlayNetworking.registerGlobalReceiver(net.methanium.veiled.network.payload.gameplay.ShopNotificationPayload.TYPE,
            (payload, context) -> context.client().execute(() -> {
                var current = ClientGameState.view();
                if (current == null || !current.matchId().equals(payload.matchId())) return;
                Component product = Component.translatable("item." + payload.definitionId().replace(':', '.'));
                net.methanium.veiled.client.hud.ClientUiState.showPopup(Component.translatable(
                    "screen.veiled.shop.event." + payload.event(), product, payload.amount()), 100);
            }));
        ClientPlayNetworking.registerGlobalReceiver(net.methanium.veiled.network.payload.gameplay.LocatorPresentationPayload.TYPE,
            (payload, context) -> context.client().execute(() ->
                net.methanium.veiled.client.locator.ClientLocatorBarState.receive(payload)));
        ClientPlayNetworking.registerGlobalReceiver(net.methanium.veiled.network.payload.match.MatchClockPayload.TYPE,
            (payload, context) -> context.client().execute(() -> {
                ClientAudienceState.receive(payload.view());
                boolean received = ClientGameState.receive(payload.view());
                if (received
                        && context.client().gui.screen() instanceof LiveVeiledScreen live) live.refreshFromView();
            }));
        ClientPlayNetworking.registerGlobalReceiver(net.methanium.veiled.network.payload.match.LobbyPresencePayload.TYPE,
            (payload, context) -> context.client().execute(() -> VeiledDiscordPresence.onLobbyCount(payload.waitingPlayers())));
        ClientPlayNetworking.registerGlobalReceiver(net.methanium.veiled.network.payload.match.PlayerPresenceSnapshotPayload.TYPE,
            (payload, context) -> context.client().execute(() -> ClientAudienceState.receive(payload)));
        ClientPlayNetworking.registerGlobalReceiver(net.methanium.veiled.network.payload.match.ObserverMatchViewPayload.TYPE,
            (payload, context) -> context.client().execute(() -> ClientAudienceState.receive(payload.view())));
        ClientPlayNetworking.registerGlobalReceiver(net.methanium.veiled.network.payload.gameplay.InteractionFeedbackPayload.TYPE,
            (payload, context) -> context.client().execute(() -> ClientUiState.receiveInteractionFeedback(payload)));
        ClientDoorKnocking.register();
        ClientPlayNetworking.registerGlobalReceiver(net.methanium.veiled.network.payload.match.PublicMatchViewPayload.TYPE,
            (payload, context) -> context.client().execute(() -> {
                var previous = ClientGameState.view();
                if (ClientGameState.receive(payload.view())) {
                    refreshShopForDayChange(previous, ClientGameState.view(), context.client());
                    VeiledDiscordPresence.onGameView(ClientGameState.view());
                    if (context.client().gui.screen() instanceof LiveVeiledScreen live) live.refreshFromView();
                }
            }));
        ClientPlayNetworking.registerGlobalReceiver(net.methanium.veiled.network.payload.match.PrivatePlayerViewPayload.TYPE,
            (payload, context) -> context.client().execute(() -> {
                var previous = ClientGameState.view();
                if (ClientGameState.receive(payload.view(), context.player().getUUID())) {
                    refreshShopForDayChange(previous, ClientGameState.view(), context.client());
                    VeiledDiscordPresence.onGameView(ClientGameState.view());
                    if (context.client().gui.screen() instanceof LiveVeiledScreen live) live.refreshFromView();
                }
            }));
        registerRoomReceiver(net.methanium.veiled.network.payload.setup.LobbySetupAccessPayload.TYPE,
            (payload, context) -> context.client().execute(() -> {
                ClientInventoryPolicyState.update(payload.inventoryRestricted());
                var room = ClientRoomState.view();
                if (room != null && room.mode() == net.methanium.veiled.network.view.WaitingMode.PRIVATE_ROOM) return;
                ClientLobbySetupAccessState.update(payload.allowed());
                if (!payload.inventoryRestricted() && context.client().gui.screen()
                        instanceof net.methanium.veiled.client.screen.VeiledScreen) context.client().gui.setScreen(null);
                if (!payload.allowed() && net.methanium.veiled.client.screen.RoomNavigation.isSetupScreen(context.client().gui.screen()))
                    context.client().gui.setScreen(null);
            }));
        registerRoomReceiver(net.methanium.veiled.network.payload.setup.MatchSetupPayload.TYPE,
            (payload, context) -> context.client().execute(() -> {
                boolean changed = ClientMatchSetupState.update(payload.view());
                if (!payload.view().equals(ClientMatchSetupState.view())) return;
                if (payload.view().selectedMapId() == null) ClientGameSettingsState.clear();
                Screen current = context.client().gui.screen();
                if (payload.open()) context.client().gui.setScreen(new net.methanium.veiled.client.screen.SetupDashboardScreen());
                else if (changed && !(current instanceof net.methanium.veiled.client.screen.SetupDashboardScreen)
                        && current instanceof net.methanium.veiled.client.screen.MatchSetupViewConsumer consumer) consumer.refreshFromMatchSetup();
            }));
        registerRoomReceiver(net.methanium.veiled.network.payload.setup.SetupSnapshotPayload.TYPE,
            (payload, context) -> {
                long generation = ClientRoomState.generation();
                context.client().execute(() -> {
                    if (generation != ClientRoomState.generation()) return;
                    var room = ClientRoomState.view();
                    if (room == null || !room.roomEpoch().equals(payload.roomEpoch()) || !room.capabilities().editSetup()) return;
                    var current = ClientSetupSnapshotState.current();
                    if (current != null && payload.revision() < current.revision()) return;
                    if (payload.rosterSetup().playerCount() != payload.matchSetup().roster().playerCount()
                            || payload.gameSettings() != null && !payload.gameSettings().mapId().equals(payload.matchSetup().selectedMapId())) {
                        net.methanium.veiled.Veiled.LOGGER.warn("Rejected inconsistent setup snapshot {}", payload.revision());
                        return;
                    }
                    boolean changed = ClientSetupSnapshotState.update(payload);
                    net.methanium.veiled.client.screen.SetupDashboardModel.observe(payload);
                    ClientMatchSetupState.update(payload.matchSetup());
                    ClientRosterSetupState.update(payload.rosterSetup());
                    if (payload.gameSettings() == null) ClientGameSettingsState.clear();
                    else ClientGameSettingsState.update(payload.gameSettings());
                    if (context.client().gui.screen() instanceof net.methanium.veiled.client.screen.SetupDashboardScreen screen)
                        screen.snapshotReceived(payload.requestId(), changed);
                    else if (changed && context.client().gui.screen() instanceof net.methanium.veiled.client.screen.GameSettingsViewConsumer consumer)
                        consumer.refreshFromGameSettings();
                });
            });
        registerRoomReceiver(net.methanium.veiled.network.payload.setup.SetupSnapshotFailurePayload.TYPE,
            (payload, context) -> context.client().execute(() -> {
                if (context.client().gui.screen() instanceof net.methanium.veiled.client.screen.SetupDashboardScreen screen)
                    screen.snapshotFailed(payload.requestId(), net.minecraft.network.chat.Component.translatable(payload.errorKey()));
            }));
        ClientPlayNetworking.registerGlobalReceiver(VoiceGainSnapshotPayload.TYPE,
            (payload, context) -> context.client().execute(() -> ClientVoiceGainState.replace(payload.gains())));
        registerRoomReceiver(net.methanium.veiled.network.payload.documents.BookReferencePayload.TYPE,
            (payload, context) -> {
                long generation = ClientRoomState.generation();
                context.client().execute(() -> {
                    if (generation != ClientRoomState.generation()) return;
                    boolean changed = ClientBookReferenceState.update(payload);
                    ClientVictoryOpening.tryOpen(context.client());
                    if (!changed) return;
                    if (context.client().gui.screen() instanceof LiveVeiledScreen screen) screen.refreshFromView();
                });
            });
        ClientPlayNetworking.registerGlobalReceiver(net.methanium.veiled.network.payload.cartography.MapEditorViewPayload.TYPE,
            (payload, context) -> context.client().execute(() -> ClientMapEditorState.update(payload.view())));
        ClientPlayNetworking.registerGlobalReceiver(net.methanium.veiled.network.payload.cartography.MapEditorClosedPayload.TYPE,
            (payload, context) -> context.client().execute(() -> ClientMapEditorState.close(payload.sessionId())));
        ClientPlayNetworking.registerGlobalReceiver(net.methanium.veiled.network.payload.setup.GameSettingsPayload.TYPE, (payload, context) ->
            context.client().execute(() -> {
                boolean changed = ClientGameSettingsState.update(payload.view());
                if (!payload.view().equals(ClientGameSettingsState.view())) return;
                Screen current = context.client().gui.screen();
                if (payload.open()) context.client().gui.setScreen(new net.methanium.veiled.client.screen.SetupGameSettingsScreen(null));
                else if (changed && current instanceof net.methanium.veiled.client.screen.GameSettingsViewConsumer consumer) consumer.refreshFromGameSettings();
            }));
        ClientPlayNetworking.registerGlobalReceiver(RosterSetupPayload.TYPE, (payload, context) ->
            context.client().execute(() -> {
                boolean changed = ClientRosterSetupState.update(payload.view());
                if (!payload.view().equals(ClientRosterSetupState.view())) return;
                Screen current = context.client().gui.screen();
                if (payload.open()) context.client().gui.setScreen(new RosterSetupScreen());
                else if (changed && current instanceof RosterSetupScreen screen) screen.refresh();
                else if (changed && current instanceof RoleInfoScreen info) info.refreshFromView();
                else if (changed && current instanceof net.methanium.veiled.client.screen.SetupDashboardScreen setup) setup.refreshFromMatchSetup();
            }));
        ClientPlayNetworking.registerGlobalReceiver(
            HandStatePayload.TYPE,
            (payload, context) -> context.client().execute(() ->
                ClientHandState.set(payload.playerId(), payload.state())
            )
        );
        ClientPlayNetworking.registerGlobalReceiver(net.methanium.veiled.network.payload.gameplay.NavigationRoutePayload.TYPE,
            (payload, context) -> context.client().execute(() -> NavigationPathRenderer.update(payload)));
        ClientPlayNetworking.registerGlobalReceiver(
            SessionEndedPayload.TYPE,
            (payload, context) -> context.client().execute(() ->
                ClientMatchEndReconciler.end(payload.matchId(), context.client()))
        );
        ClientPlayNetworking.registerGlobalReceiver(
            net.methanium.veiled.network.payload.match.MatchLifecyclePayload.TYPE,
            (payload, context) -> context.client().execute(() -> {
                if (!ClientMatchLifecycleState.update(payload)) return;
                if (payload.lifecycle() != net.methanium.veiled.network.payload.match.MatchClientLifecycle.WAITING) return;
                java.util.UUID matchId = payload.matchId();
                if (matchId.equals(new java.util.UUID(0, 0))) return;
                ClientMatchEndReconciler.end(matchId, context.client());
            })
        );
        ClientPlayNetworking.registerGlobalReceiver(
            ActionResultPayload.TYPE,
            (payload, context) -> context.client().execute(() -> {
                if (payload.success() && payload.action().equals("start_match")
                        && context.client().gui.screen() instanceof net.methanium.veiled.client.screen.MatchSetupOwnedScreen) {
                    context.client().gui.setScreen(null);
                }
                if (!payload.success()) {
                    if (payload.action().equals("map_editor_action")) ClientMapEditorState.rejectCartographyEdit();
                    if (payload.action().equals("start_match") && context.client().gui.screen()
                            instanceof net.methanium.veiled.client.screen.SetupDashboardScreen setup) setup.startRejected();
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
        ClientPlayNetworking.registerGlobalReceiver(SplashPayload.TYPE, (payload, context) ->
            context.client().execute(() -> ClientUiState.receiveSplash(payload)));
    }

    private static Component diagnosticText(String key, java.util.List<String> arguments) {
        return Component.translatableWithFallback(key,
            Component.translatable("error.veiled.operation_failed").getString(), arguments.toArray());
    }

    private static <T extends net.minecraft.network.protocol.common.custom.CustomPacketPayload> void registerRoomReceiver(
            net.minecraft.network.protocol.common.custom.CustomPacketPayload.Type<T> type,
            ClientPlayNetworking.PlayPayloadHandler<T> receiver) {
        ClientPlayNetworking.registerGlobalReceiver(type, (payload, context) -> {
            var source = context.player().connection.getConnection();
            var owner = ClientRoomSession.token(source);
            context.client().execute(() -> {
                if (ClientRoomSession.owns(owner, source)) receiver.receive(payload, context);
            });
        });
    }

    private static void refreshShopForDayChange(PlayerGameView previous, PlayerGameView current,
            net.minecraft.client.Minecraft minecraft) {
        if (previous == null) return;
        if (!previous.matchId().equals(current.matchId())) {
            ClientShopState.clear();
            if (minecraft.gui.screen() instanceof net.methanium.veiled.client.screen.ShopScreen) minecraft.gui.setScreen(null);
            return;
        }
        if (previous.round() == current.round()
                || !(minecraft.gui.screen() instanceof net.methanium.veiled.client.screen.ShopScreen)) return;
        ClientPlayNetworking.send(new net.methanium.veiled.network.payload.gameplay.RequestShopViewPayload(
            current.matchId(), new java.util.UUID(0L, 0L)));
    }

    private static boolean isPhotographyAction(String action) {
        return switch (action) {
            case "camera_open", "camera_capture", "upload_photograph", "cancel_camera_capture",
                 "cancel_camera_exposure", "view_photograph" -> true;
            default -> false;
        };
    }
}
