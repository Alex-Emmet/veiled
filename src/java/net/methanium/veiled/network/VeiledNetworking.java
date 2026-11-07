package net.methanium.veiled.network;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.game.GameSession;

import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.network.payload.gameplay.NominatePayload;
import net.methanium.veiled.network.payload.match.CallEarlyEndPayload;
import net.methanium.veiled.network.payload.gameplay.SelectAbilityPayload;
import net.methanium.veiled.network.payload.gameplay.ClearAbilityDecisionPayload;
import net.methanium.veiled.network.payload.gameplay.PassAbilityPayload;
import net.methanium.veiled.network.payload.gameplay.ToggleHandPayload;
import net.methanium.veiled.network.payload.match.SessionEndedPayload;
import net.methanium.veiled.network.payload.gameplay.ActionResultPayload;
import net.methanium.veiled.network.payload.inventory.HandStatePayload;
import net.methanium.veiled.network.payload.match.SplashPayload;
import net.methanium.veiled.network.payload.gameplay.AnswerPromptPayload;
import net.methanium.veiled.network.payload.setup.RosterSetupPayload;
import net.methanium.veiled.network.payload.setup.SetRoleEnabledPayload;
import net.methanium.veiled.network.payload.setup.RolePoolOperationPayload;
import net.methanium.veiled.network.payload.setup.MatchSetupPayload;
import net.methanium.veiled.network.payload.setup.RequestMatchSetupPayload;
import net.methanium.veiled.network.payload.setup.SetupSnapshotPayload;
import net.methanium.veiled.network.payload.setup.SetupSnapshotFailurePayload;
import net.methanium.veiled.network.payload.setup.SelectMatchMapPayload;
import net.methanium.veiled.network.payload.match.StartMatchPayload;
import net.methanium.veiled.server.GameManager;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.GameRuleException;
import net.methanium.veiled.server.VeiledPermissions;
import net.methanium.veiled.game.ability.AbilityTarget;

public final class VeiledNetworking {
    private VeiledNetworking() {}

    public static void registerPayloadTypes() {
        CartographyNetworking.registerTypes();
        ShopNetworking.registerTypes();
        DocumentNetworking.registerTypes();
        PayloadTypeRegistry.serverboundPlay().register(
            net.methanium.veiled.network.payload.inventory.BeginItemThrowPayload.TYPE,
            net.methanium.veiled.network.payload.inventory.BeginItemThrowPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(
            net.methanium.veiled.network.payload.inventory.FinishItemThrowPayload.TYPE,
            net.methanium.veiled.network.payload.inventory.FinishItemThrowPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(
            net.methanium.veiled.network.payload.inventory.InteractGroundItemPayload.TYPE,
            net.methanium.veiled.network.payload.inventory.InteractGroundItemPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(
            net.methanium.veiled.network.payload.inventory.RequestVeiledInventoryPayload.TYPE,
            net.methanium.veiled.network.payload.inventory.RequestVeiledInventoryPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(
            net.methanium.veiled.network.payload.inventory.SetActiveItemPopupPayload.TYPE,
            net.methanium.veiled.network.payload.inventory.SetActiveItemPopupPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(
            net.methanium.veiled.network.payload.inventory.CloseItemPopupPayload.TYPE,
            net.methanium.veiled.network.payload.inventory.CloseItemPopupPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(
            net.methanium.veiled.network.payload.inventory.ChangeItemPopupPagePayload.TYPE,
            net.methanium.veiled.network.payload.inventory.ChangeItemPopupPagePayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(
            net.methanium.veiled.network.payload.inventory.PopupActionPayload.TYPE,
            net.methanium.veiled.network.payload.inventory.PopupActionPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(
            net.methanium.veiled.network.payload.inventory.PopupStatePayload.TYPE,
            net.methanium.veiled.network.payload.inventory.PopupStatePayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(
            net.methanium.veiled.network.payload.inventory.ItemPopupFeedbackPayload.TYPE,
            net.methanium.veiled.network.payload.inventory.ItemPopupFeedbackPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(
            net.methanium.veiled.network.payload.inventory.CameraAttachmentInfoPayload.TYPE,
            net.methanium.veiled.network.payload.inventory.CameraAttachmentInfoPayload.CODEC);
        PhotographyNetworking.registerTypes();
        PayloadTypeRegistry.clientboundPlay().register(net.methanium.veiled.network.payload.gameplay.LocatorPresentationPayload.TYPE,
            net.methanium.veiled.network.payload.gameplay.LocatorPresentationPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(net.methanium.veiled.network.payload.match.LobbyPresencePayload.TYPE,
            net.methanium.veiled.network.payload.match.LobbyPresencePayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(net.methanium.veiled.network.payload.match.PlayerPresenceSnapshotPayload.TYPE,
            net.methanium.veiled.network.payload.match.PlayerPresenceSnapshotPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(net.methanium.veiled.network.payload.match.ObserverMatchViewPayload.TYPE,
            net.methanium.veiled.network.payload.match.ObserverMatchViewPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(net.methanium.veiled.network.payload.gameplay.KnockDoorPayload.TYPE,
            net.methanium.veiled.network.payload.gameplay.KnockDoorPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(net.methanium.veiled.network.payload.gameplay.KnockAvailabilityPayload.TYPE,
            net.methanium.veiled.network.payload.gameplay.KnockAvailabilityPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(
            net.methanium.veiled.network.payload.gameplay.PortalInteractionSnapshotPayload.TYPE,
            net.methanium.veiled.network.payload.gameplay.PortalInteractionSnapshotPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(net.methanium.veiled.network.payload.gameplay.NavigationManifestPayload.TYPE,
            net.methanium.veiled.network.payload.gameplay.NavigationManifestPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(net.methanium.veiled.network.payload.gameplay.NavigationGraphFragmentPayload.TYPE,
            net.methanium.veiled.network.payload.gameplay.NavigationGraphFragmentPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(net.methanium.veiled.network.payload.gameplay.NavigationAccessPayload.TYPE,
            net.methanium.veiled.network.payload.gameplay.NavigationAccessPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(net.methanium.veiled.network.payload.gameplay.NavigationGraphRequestPayload.TYPE,
            net.methanium.veiled.network.payload.gameplay.NavigationGraphRequestPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(net.methanium.veiled.network.payload.match.MatchClientLoadingPayload.TYPE,
            net.methanium.veiled.network.payload.match.MatchClientLoadingPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(net.methanium.veiled.network.payload.match.MatchClientReadyPayload.TYPE,
            net.methanium.veiled.network.payload.match.MatchClientReadyPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(net.methanium.veiled.network.payload.match.MatchClockPayload.TYPE,
            net.methanium.veiled.network.payload.match.MatchClockPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(net.methanium.veiled.network.payload.match.PublicMatchViewPayload.TYPE,
            net.methanium.veiled.network.payload.match.PublicMatchViewPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(net.methanium.veiled.network.payload.match.PrivatePlayerViewPayload.TYPE,
            net.methanium.veiled.network.payload.match.PrivatePlayerViewPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(net.methanium.veiled.network.payload.gameplay.NavigationRoutePayload.TYPE,
            net.methanium.veiled.network.payload.gameplay.NavigationRoutePayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(net.methanium.veiled.network.payload.setup.LobbySetupAccessPayload.TYPE,
            net.methanium.veiled.network.payload.setup.LobbySetupAccessPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(net.methanium.veiled.network.payload.setup.SetLobbyParticipantStatePayload.TYPE,
            net.methanium.veiled.network.payload.setup.SetLobbyParticipantStatePayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(MatchSetupPayload.TYPE, MatchSetupPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(RequestMatchSetupPayload.TYPE, RequestMatchSetupPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(net.methanium.veiled.network.payload.setup.ApplyMatchPresetPayload.TYPE,
            net.methanium.veiled.network.payload.setup.ApplyMatchPresetPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(SetupSnapshotPayload.TYPE, SetupSnapshotPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(SetupSnapshotFailurePayload.TYPE, SetupSnapshotFailurePayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(SelectMatchMapPayload.TYPE, SelectMatchMapPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(StartMatchPayload.TYPE, StartMatchPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(net.methanium.veiled.network.payload.gameplay.VoiceGainSnapshotPayload.TYPE,
            net.methanium.veiled.network.payload.gameplay.VoiceGainSnapshotPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(
            net.methanium.veiled.network.payload.cartography.MapEditorActionPayload.TYPE,
            net.methanium.veiled.network.payload.cartography.MapEditorActionPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(net.methanium.veiled.network.payload.documents.BookReferencePayload.TYPE,
            net.methanium.veiled.network.payload.documents.BookReferencePayload.CODEC);
        PayloadTypeRegistry
            .serverboundPlay()
            .register(
                ToggleHandPayload.TYPE,
                ToggleHandPayload.CODEC
            );

        PayloadTypeRegistry
            .serverboundPlay()
            .register(
                SelectAbilityPayload.TYPE,
                SelectAbilityPayload.CODEC
            );

        PayloadTypeRegistry
            .serverboundPlay()
            .register(
                ClearAbilityDecisionPayload.TYPE,
                ClearAbilityDecisionPayload.CODEC
            );

        PayloadTypeRegistry.serverboundPlay().register(PassAbilityPayload.TYPE, PassAbilityPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(CallEarlyEndPayload.TYPE, CallEarlyEndPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(SetRoleEnabledPayload.TYPE, SetRoleEnabledPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(RolePoolOperationPayload.TYPE, RolePoolOperationPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(net.methanium.veiled.network.payload.setup.SetRosterCountsPayload.TYPE,
            net.methanium.veiled.network.payload.setup.SetRosterCountsPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(net.methanium.veiled.network.payload.setup.ApplyRosterPresetPayload.TYPE,
            net.methanium.veiled.network.payload.setup.ApplyRosterPresetPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(net.methanium.veiled.network.payload.setup.SetGameSettingOverridePayload.TYPE,
            net.methanium.veiled.network.payload.setup.SetGameSettingOverridePayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(net.methanium.veiled.network.payload.setup.ClearGameSettingOverridePayload.TYPE,
            net.methanium.veiled.network.payload.setup.ClearGameSettingOverridePayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(net.methanium.veiled.network.payload.setup.ClearAllGameSettingOverridesPayload.TYPE,
            net.methanium.veiled.network.payload.setup.ClearAllGameSettingOverridesPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(net.methanium.veiled.network.payload.setup.ApplyGameSettingOverridesPayload.TYPE,
            net.methanium.veiled.network.payload.setup.ApplyGameSettingOverridesPayload.CODEC);

        PayloadTypeRegistry
            .serverboundPlay()
            .register(
                NominatePayload.TYPE,
                NominatePayload.CODEC
            );

        PayloadTypeRegistry
            .serverboundPlay()
            .register(
                AnswerPromptPayload.TYPE,
                AnswerPromptPayload.CODEC
            );

        PayloadTypeRegistry
            .clientboundPlay()
            .register(
                SessionEndedPayload.TYPE,
                SessionEndedPayload.CODEC
            );
        PayloadTypeRegistry.clientboundPlay().register(
            net.methanium.veiled.network.payload.match.MatchLifecyclePayload.TYPE,
            net.methanium.veiled.network.payload.match.MatchLifecyclePayload.CODEC);
        PayloadTypeRegistry
            .clientboundPlay()
            .register(
                ActionResultPayload.TYPE,
                ActionResultPayload.CODEC
            );
        PayloadTypeRegistry
            .clientboundPlay()
            .register(
                HandStatePayload.TYPE,
                HandStatePayload.CODEC
            );
        PayloadTypeRegistry.clientboundPlay().register(SplashPayload.TYPE, SplashPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(net.methanium.veiled.network.payload.gameplay.InteractionFeedbackPayload.TYPE,
            net.methanium.veiled.network.payload.gameplay.InteractionFeedbackPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(net.methanium.veiled.network.payload.gameplay.FingerprintResultPayload.TYPE,
            net.methanium.veiled.network.payload.gameplay.FingerprintResultPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(RosterSetupPayload.TYPE, RosterSetupPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(net.methanium.veiled.network.payload.setup.GameSettingsPayload.TYPE,
            net.methanium.veiled.network.payload.setup.GameSettingsPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(net.methanium.veiled.network.payload.cartography.MapEditorViewPayload.TYPE,
            net.methanium.veiled.network.payload.cartography.MapEditorViewPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(net.methanium.veiled.network.payload.cartography.MapEditorClosedPayload.TYPE,
            net.methanium.veiled.network.payload.cartography.MapEditorClosedPayload.CODEC);
    }

    public static void registerServerReceivers() {
        CartographyNetworking.registerServer();
        ShopNetworking.registerServer();
        DocumentNetworking.registerServer();
        ServerPlayNetworking.registerGlobalReceiver(
            net.methanium.veiled.network.payload.inventory.BeginItemThrowPayload.TYPE,
            (payload, context) -> {
                var manager = ServerRuntime.find(context.server());
                if (manager != null) manager.itemThrows().begin(context.player(), payload);
            });
        ServerPlayNetworking.registerGlobalReceiver(
            net.methanium.veiled.network.payload.inventory.FinishItemThrowPayload.TYPE,
            (payload, context) -> {
                var manager = ServerRuntime.find(context.server());
                if (manager != null) manager.itemThrows().finish(context.player(), payload);
            });
        ServerPlayNetworking.registerGlobalReceiver(
            net.methanium.veiled.network.payload.inventory.InteractGroundItemPayload.TYPE,
            (payload, context) -> {
                var manager = ServerRuntime.find(context.server());
                if (manager == null) return;
                GameSession session = manager.session();
                if (session == null || !session.matchId().value().equals(payload.matchId())) return;
                new net.methanium.veiled.server.item.GroundItemInteractionService()
                    .interact(manager, session, context.player(), payload);
            });
        ServerPlayNetworking.registerGlobalReceiver(
            net.methanium.veiled.network.payload.inventory.RequestVeiledInventoryPayload.TYPE,
            (payload, context) -> {
                var player = context.player();
                var manager = ServerRuntime.get(context.server());
                var session = manager.session();
                if (!manager.matchMutationsAllowed(session) || !session.matchId().value().equals(payload.matchId())) return;
                try {
                    session.requireParticipant(player.getUUID());
                    player.openMenu(new net.fabricmc.fabric.api.menu.v1.ExtendedMenuProvider<Boolean>() {
                        @Override public Boolean getScreenOpeningData(net.minecraft.server.level.ServerPlayer owner) {
                            return Boolean.TRUE;
                        }

                        @Override public net.minecraft.network.chat.Component getDisplayName() {
                            return net.minecraft.network.chat.Component.translatable("screen.veiled.main");
                        }

                        @Override public net.minecraft.world.inventory.AbstractContainerMenu createMenu(
                                int containerId, net.minecraft.world.entity.player.Inventory inventory,
                                net.minecraft.world.entity.player.Player owner) {
                            return new net.methanium.veiled.server.item.VeiledInventoryMenu(
                                containerId, inventory, session, owner.getUUID());
                        }
                    });
                } catch (RuntimeException rejected) {
                    sendFailure(player, "request_inventory", rejected);
                }
            });
        ServerPlayNetworking.registerGlobalReceiver(
            net.methanium.veiled.network.payload.inventory.SetActiveItemPopupPayload.TYPE,
            (payload, context) -> {
                var player = context.player();
                if (player.containerMenu.containerId != payload.containerId()
                        || !(player.containerMenu instanceof net.methanium.veiled.server.item.VeiledInventoryMenu menu)) return;
                var state = menu.togglePopup(player, payload.itemId(), payload.sourceMenuSlot());
                if (state != null) {
                    menu.broadcastChanges();
                    ServerPlayNetworking.send(player,
                        new net.methanium.veiled.network.payload.inventory.PopupStatePayload(state.containerId(), state.open(),
                            state.popupSessionId(), state.sourceItemId(), state.sourceMenuSlot(), state.page(), state.generation()));
                }
            });
        ServerPlayNetworking.registerGlobalReceiver(
            net.methanium.veiled.network.payload.inventory.CloseItemPopupPayload.TYPE,
            (payload, context) -> {
                var player = context.player();
                if (player.containerMenu.containerId != payload.containerId()
                        || !(player.containerMenu instanceof net.methanium.veiled.server.item.VeiledInventoryMenu menu)
                        || !menu.matchesPopup(payload.popupSessionId(), payload.generation())) return;
                var state = menu.closePopup();
                menu.broadcastChanges();
                ServerPlayNetworking.send(player, state);
            });
        ServerPlayNetworking.registerGlobalReceiver(
            net.methanium.veiled.network.payload.inventory.ChangeItemPopupPagePayload.TYPE,
            (payload, context) -> {
                var player = context.player();
                if (player.containerMenu.containerId != payload.containerId()
                        || !(player.containerMenu instanceof net.methanium.veiled.server.item.VeiledInventoryMenu menu)) return;
                var state = menu.changePopupPage(player, payload.popupSessionId(), payload.generation(), payload.page());
                if (state != null) {
                    menu.broadcastChanges();
                    ServerPlayNetworking.send(player, state);
                }
            });
        ServerPlayNetworking.registerGlobalReceiver(
            net.methanium.veiled.network.payload.inventory.PopupActionPayload.TYPE,
            (payload, context) -> {
                var player = context.player();
                if (player.containerMenu.containerId != payload.containerId()
                        || !(player.containerMenu instanceof net.methanium.veiled.server.item.VeiledInventoryMenu menu)
                        || !menu.matchesPopup(payload.popupSessionId(), payload.generation())) return;
                try {
                    var manager = ServerRuntime.get(context.server());
                    var session = manager.session();
                    if (!net.methanium.veiled.server.item.MatchPhysicalAccess.participant(
                            manager, session, player)) {
                        throw new IllegalStateException("Match is not active");
                    }
                    var source = menu.validatedPopupSource(player);
                    if (source == null) throw new IllegalStateException("Popup source is no longer in its locked slot");
                    switch (payload.actionId()) {
                        case "make_letter", "make_contract", "make_will" -> {
                            if (source.kind() != net.methanium.veiled.game.item.ItemKind.TORN_PAGE
                                    || session.phase() != net.methanium.veiled.game.MatchPhase.FREE_DAY) {
                                throw new IllegalStateException("Document action is unavailable");
                            }
                            var kind = switch (payload.actionId()) {
                                case "make_letter" -> net.methanium.veiled.game.document.DocumentRecord.Kind.LETTER;
                                case "make_contract" -> net.methanium.veiled.game.document.DocumentRecord.Kind.CONTRACT;
                                default -> net.methanium.veiled.game.document.DocumentRecord.Kind.LAST_WILL;
                            };
                            var recipient = payload.targetPlayer() == null ? null : session.findPlayer(payload.targetPlayer());
                            if (recipient == null || !recipient.alive() || recipient.id().equals(player.getUUID())) {
                                throw new IllegalArgumentException("Choose a living recipient");
                            }
                            var seal = findPopupSeal(player, session);
                            var result = session.itemOperations().sealDocument(player.getUUID(), payload.requestId(),
                                source.id(), seal.id(), kind, payload.targetPlayer(), context.server().getTickCount());
                            requirePopupSuccess(result);
                        }
                        case "send_letter" -> {
                            var recipient = payload.targetPlayer() == null ? null : session.findPlayer(payload.targetPlayer());
                            if (source.kind() != net.methanium.veiled.game.item.ItemKind.LETTER
                                    || recipient == null || !recipient.alive()
                                    || recipient.id().equals(player.getUUID())) {
                                throw new IllegalArgumentException("Choose another living letter recipient");
                            }
                            var result = session.itemOperations().sendLetter(player.getUUID(), payload.requestId(),
                                source.id(), payload.targetPlayer(), session.phase(), session.round(), context.server().getTickCount());
                            requirePopupSuccess(result);
                        }
                        case "sign_contract" -> {
                            if (source.kind() != net.methanium.veiled.game.item.ItemKind.CONTRACT) {
                                throw new IllegalArgumentException("Selected item is not a contract");
                            }
                            var seal = findPopupSeal(player, session);
                            var result = session.itemOperations().signContract(player.getUUID(), payload.requestId(),
                                source.id(), seal.id(), context.server().getTickCount());
                            requirePopupSuccess(result);
                        }
                        case "register_will" -> {
                            if (source.kind() != net.methanium.veiled.game.item.ItemKind.LAST_WILL) {
                                throw new IllegalArgumentException("Selected item is not a will");
                            }
                            UUID documentId = session.documents().documentForItem(source.id());
                            UUID recipient = session.documents().require(documentId).recipient();
                            var result = session.itemOperations().registerWill(player.getUUID(), payload.requestId(),
                                source.id(), recipient, session.phase(), context.server().getTickCount());
                            requirePopupSuccess(result);
                        }
                        case "open_notebook" -> {
                            if (source.kind() != net.methanium.veiled.game.item.ItemKind.NOTEBOOK) {
                                throw new IllegalArgumentException("Selected item is not a notebook");
                            }
                            net.methanium.veiled.network.DocumentNetworking.openNotebookPage(
                                player, session, source.id(), 0);
                        }
                        case "inspect_item" -> {
                            if (source.kind() != net.methanium.veiled.game.item.ItemKind.FINGERPRINT_POWDER
                                    || payload.targetItemId() == null || payload.targetPlayer() != null) {
                                throw new IllegalArgumentException("Choose an accessible Veiled item to inspect");
                            }
                            var result = session.itemOperations().investigate(player.getUUID(), payload.requestId(),
                                source.id(), payload.targetItemId(), context.server().getTickCount());
                            requirePopupSuccess(result);
                            ServerPlayNetworking.send(player, new net.methanium.veiled.network.payload.gameplay.FingerprintResultPayload(
                                session.matchId().value(), payload.targetItemId(), result.affectedItems()));
                        }
                        default -> throw new IllegalArgumentException("Unknown popup action");
                    }
                    session.host().reconcileMatchInventory(session, player.getUUID());
                    var closed = menu.closePopup();
                    ServerPlayNetworking.send(player, closed);
                    menu.broadcastChanges();
                } catch (RuntimeException failure) {
                    sendFailure(player, "popup_action", failure);
                }
            });
        PhotographyNetworking.registerServer();
        ServerPlayNetworking.registerGlobalReceiver(net.methanium.veiled.network.payload.gameplay.KnockDoorPayload.TYPE,
            (payload, context) -> ServerRuntime.get(context.server()).knockOnMatchDoor(context.player(), payload.position()));
        ServerPlayNetworking.registerGlobalReceiver(net.methanium.veiled.network.payload.gameplay.NavigationGraphRequestPayload.TYPE,
            (payload, context) -> ServerRuntime.get(context.server()).requestNavigationGraph(
                context.player().getUUID(), payload.matchId(), payload.hash()));
        ServerPlayNetworking.registerGlobalReceiver(net.methanium.veiled.network.payload.match.MatchClientReadyPayload.TYPE,
            (payload, context) -> ServerRuntime.get(context.server()).matchClientReady(
                context.player().getUUID(), payload.matchId(), payload.token()));
        ServerPlayNetworking.registerGlobalReceiver(net.methanium.veiled.network.payload.setup.SetLobbyParticipantStatePayload.TYPE,
            (payload, context) -> {
                var player = context.player();
                if (!VeiledPermissions.canAdminister(player.createCommandSourceStack())) {
                    sendFailure(player, "set_lobby_participant", "PERMISSION_DENIED"); return;
                }
                try {
                    var manager = ServerRuntime.get(context.server());
                    if (manager.waitingPlayerStatuses().stream().noneMatch(status -> status.playerId().equals(payload.playerId())))
                        throw new GameRuleException("UNKNOWN_PLAYER");
                    manager.setWaitingJoinState(payload.playerId(), manager.knownPlayerName(payload.playerId()), payload.state());
                } catch (RuntimeException exception) { sendFailure(player, "set_lobby_participant", exception); }
            });
        ServerPlayNetworking.registerGlobalReceiver(RequestMatchSetupPayload.TYPE, (payload, context) -> {
            var player = context.player();
            try {
                var manager = ServerRuntime.get(context.server());
                if (!manager.canOpenLobbySetup(player)) {
                    ServerPlayNetworking.send(player, new SetupSnapshotFailurePayload(payload.requestId(), "error.veiled.setup.unavailable"));
                    return;
                }
                manager.sendSetupSnapshot(player, payload.requestId());
            } catch (RuntimeException exception) {
                Veiled.LOGGER.error("Could not send match setup snapshot to {}", player.getUUID(), exception);
                try { ServerPlayNetworking.send(player, new SetupSnapshotFailurePayload(payload.requestId(), "error.veiled.setup.snapshot_failed")); }
                catch (RuntimeException deliveryFailure) { Veiled.LOGGER.warn("Setup failure response could not be sent to {}", player.getUUID(), deliveryFailure); }
            }
        });
        ServerPlayNetworking.registerGlobalReceiver(SelectMatchMapPayload.TYPE, (payload, context) -> {
            var player = context.player();
            if (!VeiledPermissions.canAdminister(player.createCommandSourceStack())) {
                sendFailure(player, "select_match_map", "PERMISSION_DENIED"); return;
            }
            try { ServerRuntime.get(context.server()).selectMap(payload.mapId(), payload.clearOverrides()); }
            catch (RuntimeException exception) { sendFailure(player, "select_match_map", exception); return; }
            acknowledgeCommit(player, "select_match_map");
        });
        ServerPlayNetworking.registerGlobalReceiver(StartMatchPayload.TYPE, (payload, context) -> {
            var player = context.player();
            if (!VeiledPermissions.canAdminister(player.createCommandSourceStack())) {
                sendFailure(player, "start_match", "PERMISSION_DENIED"); return;
            }
            try {
                ServerRuntime.get(context.server()).startGame(player.getUUID(), payload.expectedSetupRevision());
            } catch (RuntimeException exception) {
                sendFailure(player, "start_match", exception);
                var manager = ServerRuntime.get(context.server());
                if (manager.canOpenLobbySetup(player)) manager.sendSetupSnapshot(player, SetupSnapshotPayload.PUSH);
                return;
            }
            acknowledgeCommit(player, "start_match");
        });
        ServerPlayNetworking.registerGlobalReceiver(net.methanium.veiled.network.payload.cartography.MapEditorActionPayload.TYPE,
            (payload, context) -> {
                var player = context.player();
                var operation = new net.methanium.veiled.server.diagnostic.OperationContext(
                    "error.veiled.operation.action", java.util.List.of("map_editor_action"));
                if (!VeiledPermissions.canAdminister(player.createCommandSourceStack())) {
                    sendFailure(player, "map_editor_action", "PERMISSION_DENIED");
                    return;
                }
                long actionRevision = -1;
                try {
                    GameManager manager = ServerRuntime.get(context.server());
                    var status = manager.mapAdmin().status(player.getUUID());
                    if (status == null || !status.sessionId().equals(payload.sessionId())) {
                        throw new GameRuleException("MAP_EDITOR_SESSION_INACTIVE");
                    }
                    var previousOperation = CartographyNetworking.operations(player.getUUID(), payload.sessionId()).get(payload.operationId());
                    if (previousOperation != null) {
                        ServerPlayNetworking.send(player, new net.methanium.veiled.network.payload.cartography.CartographyEditorAckPayload(
                            payload.sessionId(), payload.operationId(), payload.revision(), previousOperation.revision(), previousOperation.accepted()));
                        if (!previousOperation.accepted()) {
                            manager.mapAdmin().publishWorkspaceChanged(manager.mapAdmin().workspaceFor(player.getUUID()));
                            sendFailure(player, "map_editor_action", "MAP_EDITOR_STALE_ACTION");
                        }
                        return;
                    }
                    operation = switch (payload.action()) {
                        case net.methanium.veiled.map.MapEditorAction.Save ignored -> new net.methanium.veiled.server.diagnostic.OperationContext(
                            "error.veiled.operation.publish_map", java.util.List.of(status.definition().id()));
                        case net.methanium.veiled.map.MapEditorAction.SaveAndExit ignored -> new net.methanium.veiled.server.diagnostic.OperationContext(
                            "error.veiled.operation.publish_map", java.util.List.of(status.definition().id()));
                        case net.methanium.veiled.map.MapEditorAction.SetGameDefault setting -> new net.methanium.veiled.server.diagnostic.OperationContext(
                            "error.veiled.operation.set_setting", java.util.List.of(setting.setting()));
                        default -> new net.methanium.veiled.server.diagnostic.OperationContext(
                            "error.veiled.operation.edit_map", java.util.List.of(status.definition().id()));
                    };
                    if (!(payload.action() instanceof net.methanium.veiled.map.MapEditorAction.Goto)
                            && status.draftRevision() != payload.revision()) {
                        manager.mapAdmin().publishWorkspaceChanged(manager.mapAdmin().workspaceFor(player.getUUID()));
                        throw new GameRuleException("MAP_EDITOR_STALE_ACTION");
                    }
                    actionRevision = status.draftRevision();
                    switch (payload.action()) {
                         case net.methanium.veiled.map.MapEditorAction.Save ignored ->
                              reportMapSave(player, status.definition().id(), manager.saveMapEditor(player), "command.veiled.maps.saved");
                         case net.methanium.veiled.map.MapEditorAction.SaveDraft ignored ->
                              reportMapSave(player, status.definition().id(), manager.saveMapDraft(player), "command.veiled.maps.draft_saved");
                         case net.methanium.veiled.map.MapEditorAction.SaveDraftAndExit ignored ->
                              reportMapSave(player, status.definition().id(), manager.saveDraftAndExitMapEditor(player), "command.veiled.maps.draft_saved_closed");
                         case net.methanium.veiled.map.MapEditorAction.Exit ignored -> manager.exitMapEditor(player);
                         case net.methanium.veiled.map.MapEditorAction.SaveAndExit ignored ->
                              reportMapSave(player, status.definition().id(), manager.saveAndExitMapEditor(player), "command.veiled.maps.saved_closed");
                        case net.methanium.veiled.map.MapEditorAction.Cancel ignored -> manager.cancelMapEditor(player);
                        case net.methanium.veiled.map.MapEditorAction.InspectAcoustic ignored ->
                            manager.inspectEditorAcoustics(player).whenCompleteAsync((lines, failure) -> {
                                if (failure != null) sendFailure(player, "inspect_acoustic", failure);
                                else lines.forEach(line -> player.sendSystemMessage(net.minecraft.network.chat.Component.literal(line)));
                            }, context.server());
                        case net.methanium.veiled.map.MapEditorAction.FitVerticalBounds ignored ->
                            manager.fitEditorVerticalBounds(player).whenCompleteAsync((bounds, failure) -> {
                                if (failure != null) sendFailure(player, "fit_vertical_bounds", failure);
                                else player.sendSystemMessage(net.minecraft.network.chat.Component.translatable(
                                    "command.veiled.map.vertical_bounds.proposed", bounds.minY(), bounds.maxY()));
                            }, context.server());
                         default -> manager.mapAdmin().applyAction(
                             player, payload.sessionId(), payload.revision(), payload.action());
                     }
                    var accepted = manager.mapAdmin().status(player.getUUID());
                    if (accepted != null) {
                        CartographyNetworking.operations(player.getUUID(), payload.sessionId()).complete(payload.operationId(), true, accepted.draftRevision());
                        ServerPlayNetworking.send(player, new net.methanium.veiled.network.payload.cartography.CartographyEditorAckPayload(
                            payload.sessionId(), payload.operationId(), payload.revision(), accepted.draftRevision(), true));
                    }
                } catch (RuntimeException exception) {
                    var status = ServerRuntime.get(context.server()).mapAdmin().status(player.getUUID());
                    if (status != null && status.sessionId().equals(payload.sessionId())) {
                        // A delivery failure after mutation must not turn a committed edit into a rejection.
                        boolean committed = actionRevision >= 0 && status.draftRevision() > actionRevision;
                        var outcome = CartographyNetworking.operations(player.getUUID(), payload.sessionId()).complete(payload.operationId(), committed, status.draftRevision());
                        ServerPlayNetworking.send(player, new net.methanium.veiled.network.payload.cartography.CartographyEditorAckPayload(
                            payload.sessionId(), payload.operationId(), payload.revision(), outcome.revision(), outcome.accepted()));
                    }
                    sendFailure(player, "map_editor_action", operation, exception);
                }
            });
        ServerPlayNetworking.registerGlobalReceiver(net.methanium.veiled.network.payload.setup.SetRosterCountsPayload.TYPE, (payload, context) -> {
            if (!VeiledPermissions.canAdminister(context.player().createCommandSourceStack())) {
                sendFailure(context.player(), "set_roster_counts", "PERMISSION_DENIED"); return;
            }
            try {
                ServerRuntime.get(context.server()).setRosterCounts(new net.methanium.veiled.game.role.RosterCounts(
                    payload.villagers(), payload.burdeners(), payload.accomplices(), payload.instigators(), payload.neutrals()));
            } catch (RuntimeException exception) { sendFailure(context.player(), "set_roster_counts", exception); }
        });
        ServerPlayNetworking.registerGlobalReceiver(net.methanium.veiled.network.payload.setup.ApplyRosterPresetPayload.TYPE, (payload, context) -> {
            if (!VeiledPermissions.canAdminister(context.player().createCommandSourceStack())) {
                sendFailure(context.player(), "apply_roster_preset", "PERMISSION_DENIED"); return;
            }
            try { ServerRuntime.get(context.server()).applyPreset(payload.presetId()); }
            catch (RuntimeException exception) { sendFailure(context.player(), "apply_roster_preset", exception); return; }
            acknowledgeCommit(context.player(), "apply_roster_preset");
        });
        ServerPlayNetworking.registerGlobalReceiver(net.methanium.veiled.network.payload.setup.ApplyMatchPresetPayload.TYPE, (payload, context) -> {
            if (!VeiledPermissions.canAdminister(context.player().createCommandSourceStack())) {
                sendFailure(context.player(), "apply_match_preset", "PERMISSION_DENIED"); return;
            }
            try { ServerRuntime.get(context.server()).applyMatchPreset(payload.presetId()); }
            catch (RuntimeException exception) { sendFailure(context.player(), "apply_match_preset", exception); return; }
            acknowledgeCommit(context.player(), "apply_match_preset");
        });
        ServerPlayNetworking.registerGlobalReceiver(net.methanium.veiled.network.payload.setup.ApplyGameSettingOverridesPayload.TYPE, (payload, context) -> {
            if (!VeiledPermissions.canAdminister(context.player().createCommandSourceStack())) {
                sendFailure(context.player(), "apply_game_settings", "PERMISSION_DENIED"); return;
            }
            try {
                ServerRuntime.get(context.server()).applyGameSettingChanges(payload.changes());
            } catch (RuntimeException exception) {
                sendFailure(context.player(), "apply_game_settings", exception);
                return;
            }
            acknowledgeCommit(context.player(), "apply_game_settings");
        });
        ServerPlayNetworking.registerGlobalReceiver(net.methanium.veiled.network.payload.setup.SetGameSettingOverridePayload.TYPE,
            (payload, context) -> {
                if (!VeiledPermissions.canAdminister(context.player().createCommandSourceStack())) {
                    sendFailure(context.player(), "set_game_setting", "PERMISSION_DENIED"); return;
                }
                try {
                    ServerRuntime.get(context.server()).setGameOverride(payload.setting(), payload.value());
                } catch (RuntimeException exception) {
                    sendFailure(context.player(), "set_game_setting", new net.methanium.veiled.server.diagnostic.OperationContext(
                        "error.veiled.operation.set_setting", java.util.List.of(payload.setting())), exception);
                    return;
                }
                acknowledgeCommit(context.player(), "set_game_setting");
            });
        ServerPlayNetworking.registerGlobalReceiver(net.methanium.veiled.network.payload.setup.ClearGameSettingOverridePayload.TYPE,
            (payload, context) -> {
                if (!VeiledPermissions.canAdminister(context.player().createCommandSourceStack())) {
                    sendFailure(context.player(), "clear_game_setting", "PERMISSION_DENIED"); return;
                }
                try {
                    ServerRuntime.get(context.server()).clearGameOverride(payload.setting());
                } catch (RuntimeException exception) { sendFailure(context.player(), "clear_game_setting", exception); return; }
                acknowledgeCommit(context.player(), "clear_game_setting");
            });
        ServerPlayNetworking.registerGlobalReceiver(net.methanium.veiled.network.payload.setup.ClearAllGameSettingOverridesPayload.TYPE,
            (payload, context) -> {
                if (!VeiledPermissions.canAdminister(context.player().createCommandSourceStack())) {
                    sendFailure(context.player(), "clear_game_settings", "PERMISSION_DENIED"); return;
                }
                try { ServerRuntime.get(context.server()).clearGameOverrides(); }
                catch (RuntimeException exception) { sendFailure(context.player(), "clear_game_settings", exception); return; }
                acknowledgeCommit(context.player(), "clear_game_settings");
            });
        ServerPlayNetworking.registerGlobalReceiver(RolePoolOperationPayload.TYPE, (payload, context) -> {
            if (!VeiledPermissions.canAdminister(context.player().createCommandSourceStack())) {
                sendFailure(context.player(), "role_pool_operation", "PERMISSION_DENIED");
                return;
            }
            try {
                ServerRuntime.get(context.server()).applyRolePoolOperation(payload.operation());
            } catch (RuntimeException exception) {
                sendFailure(context.player(), "role_pool_operation", exception);
            }
        });
        ServerPlayNetworking.registerGlobalReceiver(SetRoleEnabledPayload.TYPE, (payload, context) -> {
            boolean permitted = VeiledPermissions.canAdminister(context.player().createCommandSourceStack());
            if (!permitted) {
                sendFailure(context.player(), "set_role_enabled", "PERMISSION_DENIED");
                return;
            }
            GameManager manager = ServerRuntime.get(context.server());
            try {
                manager.setRoleEnabled(payload.roleId(), payload.enabled());
            } catch (RuntimeException exception) {
                sendFailure(context.player(), "set_role_enabled", exception);
            }
        });
        ServerPlayNetworking
            .registerGlobalReceiver(
                ToggleHandPayload.TYPE,
                (payload, context) -> {
                    GameManager manager =
                        ServerRuntime.get(
                            context.server()
                        );

                    try {
                        manager.toggleHand(context.player().getUUID(), payload.gesture());
                    } catch (RuntimeException exception) {
                        sendFailure(context.player(), "toggle_hand", exception);
                        manager.resynchronize(context.player().getUUID());
                    }
                }
            );

        ServerPlayNetworking.registerGlobalReceiver(CallEarlyEndPayload.TYPE, (payload, context) -> {
            GameManager manager = ServerRuntime.get(context.server());
            try {
                manager.callEarlyEnd(payload.matchId(), context.player().getUUID());
            } catch (RuntimeException exception) {
                sendFailure(context.player(), "call_early_end", exception);
                manager.resynchronize(context.player().getUUID());
            }
        });

        ServerPlayNetworking.registerGlobalReceiver(
            NominatePayload.TYPE,
            (payload, context) -> {
                try {
                    ServerRuntime.get(context.server()).nominate(payload.matchId(), context.player().getUUID(), payload.nominee());
                } catch (RuntimeException exception) {
                    sendFailure(context.player(), "nominate", exception);
                    ServerRuntime.get(context.server()).resynchronize(context.player().getUUID());
                }
            }
        );

        ServerPlayNetworking.registerGlobalReceiver(
            SelectAbilityPayload.TYPE,
            (payload, context) -> {
                try {
                    AbilityTarget target = payload.target().toDomain();
                    ServerRuntime.get(context.server()).selectAbility(
                        payload.matchId(), context.player().getUUID(), payload.abilityInstance(), target);
                } catch (RuntimeException exception) {
                    sendFailure(context.player(), "select_ability", exception);
                    ServerRuntime.get(context.server()).resynchronize(context.player().getUUID());
                }
            }
        );

        ServerPlayNetworking.registerGlobalReceiver(
            ClearAbilityDecisionPayload.TYPE,
            (payload, context) -> {
                try {
                    ServerRuntime.get(context.server()).clearAbilityDecision(
                        payload.matchId(), context.player().getUUID(), payload.abilityInstance());
                } catch (RuntimeException exception) {
                    sendFailure(context.player(), "clear_ability_decision", exception);
                    ServerRuntime.get(context.server()).resynchronize(context.player().getUUID());
                }
            }
        );

        ServerPlayNetworking.registerGlobalReceiver(PassAbilityPayload.TYPE, (payload, context) -> {
            GameManager manager = ServerRuntime.get(context.server());
            try {
                manager.passAbility(payload.matchId(), context.player().getUUID(), payload.abilityInstance());
            } catch (RuntimeException exception) {
                sendFailure(context.player(), "pass_ability", exception);
                manager.resynchronize(context.player().getUUID());
            }
        });

        ServerPlayNetworking.registerGlobalReceiver(
            AnswerPromptPayload.TYPE,
            (payload, context) -> {
                GameManager manager = ServerRuntime.get(context.server());
                try {
                    if (payload.skipped()) {
                        manager.skipPrompt(payload.matchId(), context.player().getUUID(), payload.promptId());
                    } else {
                        manager.answerPrompt(payload.matchId(), context.player().getUUID(), payload.promptId(),
                            payload.target().toDomain());
                    }
                } catch (RuntimeException exception) {
                    sendFailure(context.player(), "answer_prompt", exception);
                    manager.resynchronize(context.player().getUUID());
                }
            }
        );
    }

    private static void reportMapSave(net.minecraft.server.level.ServerPlayer player, String mapId,
            java.util.concurrent.CompletableFuture<Void> save, String successKey) {
        var operation = new net.methanium.veiled.server.diagnostic.OperationContext(
            successKey.startsWith("command.veiled.maps.draft_") ? "error.veiled.operation.save_draft" : "error.veiled.operation.publish_map",
            java.util.List.of(mapId));
        save.whenCompleteAsync((ignored, failure) -> {
            if (failure == null) player.sendSystemMessage(net.minecraft.network.chat.Component.translatable(successKey));
            else sendFailure(player, "save_map", operation, failure);
        }, player.level().getServer());
    }

    private static net.methanium.veiled.game.item.MatchItem findPopupSeal(
            net.minecraft.server.level.ServerPlayer player, GameSession session) {
        var adapter = new net.methanium.veiled.server.item.ItemStackAdapter();
        var inventory = player.getInventory();
        for (int slot = 0; slot <= net.minecraft.world.entity.player.Inventory.SLOT_OFFHAND; slot++) {
            int inventorySlot = slot == 9 ? net.minecraft.world.entity.player.Inventory.SLOT_OFFHAND : slot;
            var item = adapter.validate(inventory.getItem(inventorySlot), session.matchId().value(), session.items());
            if (item != null && item.kind() == net.methanium.veiled.game.item.ItemKind.SEAL
                    && item.location().equals(new net.methanium.veiled.game.item.ItemLocation.Held(
                        player.getUUID(), inventorySlot))) return item;
        }
        throw new IllegalArgumentException("No seal in the permitted inventory slots");
    }

    private static void requirePopupSuccess(net.methanium.veiled.game.item.ItemOperationResult result) {
        if (result.status() != net.methanium.veiled.game.item.ItemOperationResult.Status.SUCCEEDED) {
            throw new IllegalStateException("Popup action rejected: " + result.error());
        }
    }

    private static void acknowledgeCommit(net.minecraft.server.level.ServerPlayer player, String action) {
        try {
            ServerPlayNetworking.send(player, new ActionResultPayload(action, true, "", java.util.List.of(),
                "", java.util.List.of(), java.util.List.of()));
        } catch (RuntimeException failure) {
            Veiled.LOGGER.warn("Accepted {} but could not acknowledge it to {}", action, player.getUUID(), failure);
        }
    }

    private static void sendFailure(net.minecraft.server.level.ServerPlayer player,
            String action, Throwable failure) {
        String key = switch (action) {
            case "start_match" -> "error.veiled.operation.start_match";
            case "nominate" -> "error.veiled.operation.nominate";
            case "toggle_hand" -> "error.veiled.operation.toggle_hand";
            case "select_ability", "clear_ability_decision", "pass_ability", "answer_prompt" -> "error.veiled.operation.night_decision";
            default -> "error.veiled.operation.action";
        };
        sendFailure(player, action, new net.methanium.veiled.server.diagnostic.OperationContext(key,
            key.equals("error.veiled.operation.action") ? java.util.List.of(action) : java.util.List.of()), failure);
    }

    public static void sendFailure(net.minecraft.server.level.ServerPlayer player, String action,
            net.methanium.veiled.server.diagnostic.OperationContext operation, Throwable failure) {
        var projected = ActionFailureProjector.project(failure);
        if (!projected.clientSafe() || failure.getSuppressed().length > 0
                || net.methanium.veiled.server.diagnostic.FailureCauses.unwrap(failure).getSuppressed().length > 0) {
            Veiled.LOGGER.error("Veiled action {} failed for {}", action, player.getUUID(), failure);
        }
        var payload = new ActionResultPayload(action, false, operation.translationKey(),
            operation.arguments(), projected.messageKey(), projected.arguments(), projected.details().stream()
                .map(net.methanium.veiled.network.payload.gameplay.DiagnosticIssuePayload::from).toList());
        if (payload.details().stream().anyMatch(issue -> issue.translationKey().equals("error.veiled.diagnostics.truncated"))) {
            Veiled.LOGGER.warn("Complete validation report for action {} by {}: {}", action, player.getUUID(), projected.details());
        }
        ServerPlayNetworking.send(player, payload);
    }

    private static void sendFailure(net.minecraft.server.level.ServerPlayer player, String action, String reason) {
        sendFailure(player, action, new GameRuleException(reason));
    }
}
