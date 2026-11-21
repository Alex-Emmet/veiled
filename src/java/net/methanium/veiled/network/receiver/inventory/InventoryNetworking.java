package net.methanium.veiled.network.receiver.inventory;

import net.methanium.veiled.game.items.item.model.*;
import net.methanium.veiled.server.item.inventory.*;
import net.methanium.veiled.server.item.physical.*;

import net.methanium.veiled.game.session.state.*;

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


import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.game.session.state.GameSession;

import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.network.payload.gameplay.meeting.NominatePayload;
import net.methanium.veiled.network.payload.match.CallEarlyEndPayload;
import net.methanium.veiled.network.payload.gameplay.action.SelectAbilityPayload;
import net.methanium.veiled.network.payload.gameplay.action.ClearAbilityDecisionPayload;
import net.methanium.veiled.network.payload.gameplay.action.PassAbilityPayload;
import net.methanium.veiled.network.payload.gameplay.meeting.ToggleHandPayload;
import net.methanium.veiled.network.payload.match.SessionEndedPayload;
import net.methanium.veiled.network.payload.gameplay.feedback.ActionResultPayload;
import net.methanium.veiled.network.payload.inventory.HandStatePayload;
import net.methanium.veiled.network.payload.match.SplashPayload;
import net.methanium.veiled.network.payload.gameplay.action.AnswerPromptPayload;
import net.methanium.veiled.network.payload.setup.roster.RosterSetupPayload;
import net.methanium.veiled.network.payload.setup.snapshot.MatchSetupPayload;
import net.methanium.veiled.network.payload.setup.snapshot.RequestMatchSetupPayload;
import net.methanium.veiled.network.payload.setup.snapshot.SetupSnapshotPayload;
import net.methanium.veiled.network.payload.setup.snapshot.SetupSnapshotFailurePayload;
import net.methanium.veiled.network.payload.match.StartMatchPayload;
import net.methanium.veiled.server.GameManager;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.game.session.error.GameRuleException;
import net.methanium.veiled.server.runtime.VeiledPermissions;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;

import static net.methanium.veiled.network.VeiledNetworking.sendFailure;

public final class InventoryNetworking {
    private InventoryNetworking() {}

    public static void registerTypes() {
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
            net.methanium.veiled.network.payload.inventory.CancelInventoryOpeningPayload.TYPE,
            net.methanium.veiled.network.payload.inventory.CancelInventoryOpeningPayload.CODEC);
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
        PayloadTypeRegistry
            .clientboundPlay()
            .register(
                HandStatePayload.TYPE,
                HandStatePayload.CODEC
            );
    }

    public static void registerServer() {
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
                new net.methanium.veiled.server.item.physical.GroundItemInteractionService()
                    .interact(manager, session, context.player(), payload);
            });
        ServerPlayNetworking.registerGlobalReceiver(
            net.methanium.veiled.network.payload.inventory.RequestVeiledInventoryPayload.TYPE,
            (payload, context) -> {
                var player = context.player();
                var manager = ServerRuntime.get(context.server());
                var session = manager.session();
                if (!manager.playerInputsAllowed(session) || !session.matchId().value().equals(payload.matchId())) return;
                try {
                    session.requireParticipant(player.getUUID());
                    player.openMenu(new net.fabricmc.fabric.api.menu.v1.ExtendedMenuProvider<java.util.UUID>() {
                        @Override public java.util.UUID getScreenOpeningData(net.minecraft.server.level.ServerPlayer owner) {
                            return payload.requestId();
                        }

                        @Override public net.minecraft.network.chat.Component getDisplayName() {
                            return net.minecraft.network.chat.Component.translatable("screen.veiled.main");
                        }

                        @Override public net.minecraft.world.inventory.AbstractContainerMenu createMenu(
                                int containerId, net.minecraft.world.entity.player.Inventory inventory,
                                net.minecraft.world.entity.player.Player owner) {
                            return new net.methanium.veiled.server.item.inventory.VeiledInventoryMenu(
                                containerId, inventory, session, owner.getUUID(), payload.requestId());
                        }
                    });
                } catch (RuntimeException rejected) {
                    sendFailure(player, "request_inventory", rejected);
                }
            });
        ServerPlayNetworking.registerGlobalReceiver(
            net.methanium.veiled.network.payload.inventory.CancelInventoryOpeningPayload.TYPE,
            (payload, context) -> {
                var player = context.player();
                if (player.containerMenu instanceof net.methanium.veiled.server.item.inventory.VeiledInventoryMenu menu
                        && menu.containerId == payload.containerId() && payload.requestId().equals(menu.openingRequestId())) {
                    player.doCloseContainer();
                } else if (player.containerMenu instanceof net.methanium.veiled.server.item.inventory.ObserverInventoryMenu menu
                        && menu.containerId == payload.containerId() && payload.requestId().equals(menu.openingData().requestId())) {
                    player.doCloseContainer();
                }
            });
        ServerPlayNetworking.registerGlobalReceiver(
            net.methanium.veiled.network.payload.inventory.SetActiveItemPopupPayload.TYPE,
            (payload, context) -> {
                var player = context.player();
                var menu = popupMenu(player, payload.containerId());
                // A client without the current popup payload cannot display page state, so it never opens one.
                if (menu == null || !ServerPlayNetworking.canSend(player,
                        net.methanium.veiled.network.payload.inventory.PopupStatePayload.TYPE)) return;
                publishPopupState(player, menu, menu.togglePopup(player, payload.itemId(), payload.sourceMenuSlot()));
            });
        ServerPlayNetworking.registerGlobalReceiver(
            net.methanium.veiled.network.payload.inventory.CloseItemPopupPayload.TYPE,
            (payload, context) -> {
                var player = context.player();
                var menu = popupMenu(player, payload.containerId());
                if (menu == null || !menu.matchesPopup(payload.popupSessionId(), payload.generation())) return;
                publishPopupState(player, menu, menu.closePopup());
            });
        ServerPlayNetworking.registerGlobalReceiver(
            net.methanium.veiled.network.payload.inventory.ChangeItemPopupPagePayload.TYPE,
            (payload, context) -> {
                var player = context.player();
                var menu = popupMenu(player, payload.containerId());
                if (menu == null) return;
                publishPopupState(player, menu,
                    menu.changePopupPage(player, payload.popupSessionId(), payload.generation(), payload.page()));
            });
        ServerPlayNetworking.registerGlobalReceiver(
            net.methanium.veiled.network.payload.inventory.PopupActionPayload.TYPE,
            (payload, context) -> {
                var player = context.player();
                var menu = popupMenu(player, payload.containerId());
                if (payload.actionId().equals("read_document")) {
                    net.methanium.veiled.network.receiver.documents.PhysicalDocumentNetworking.read(player, menu, payload);
                    return;
                }
                if (menu == null || !menu.matchesPopup(payload.popupSessionId(), payload.generation())) return;
                if (!net.methanium.veiled.game.items.item.transaction.ItemRequestIds.timed(payload.requestId())) return;
                try {
                    var manager = ServerRuntime.get(context.server());
                    var session = manager.session();
                    if (!net.methanium.veiled.server.item.physical.MatchPhysicalAccess.mutation(
                            manager, session, player)) {
                        throw new IllegalStateException("Match is not active");
                    }
                    var source = menu.validatedPopupSource(player);
                    if (source == null) throw new IllegalStateException("Popup source is no longer in its locked slot");
                    switch (payload.actionId()) {
                        case "make_letter", "make_contract", "make_will" -> {
                            if (source.kind() != net.methanium.veiled.game.items.item.model.ItemKind.TORN_PAGE
                                    || session.phase() != net.methanium.veiled.game.session.state.MatchPhase.FREE_DAY) {
                                throw new IllegalStateException("Document action is unavailable");
                            }
                            var kind = switch (payload.actionId()) {
                                case "make_letter" -> net.methanium.veiled.game.items.document.DocumentRecord.Kind.LETTER;
                                case "make_contract" -> net.methanium.veiled.game.items.document.DocumentRecord.Kind.CONTRACT;
                                default -> net.methanium.veiled.game.items.document.DocumentRecord.Kind.LAST_WILL;
                            };
                            var recipient = payload.targetPlayer() == null ? null : session.findPlayer(payload.targetPlayer());
                            if (recipient == null || !recipient.alive() || recipient.id().equals(player.getUUID())) {
                                throw new IllegalArgumentException("Choose a living recipient");
                            }
                            var seal = findPopupSeal(player, session);
                            var result = session.itemOperations().sealDocument(player.getUUID(), payload.requestId(),
                                source.id(), seal.id(), kind, payload.targetPlayer(), session.currentTick());
                            requirePopupSuccess(result);
                        }
                        case "send_letter" -> {
                            var recipient = payload.targetPlayer() == null ? null : session.findPlayer(payload.targetPlayer());
                            if (source.kind() != net.methanium.veiled.game.items.item.model.ItemKind.LETTER
                                    || recipient == null || !recipient.alive()
                                    || recipient.id().equals(player.getUUID())) {
                                throw new IllegalArgumentException("Choose another living letter recipient");
                            }
                            var result = session.itemOperations().sendLetter(player.getUUID(), payload.requestId(),
                                source.id(), payload.targetPlayer(), session.phase(), session.round(), session.currentTick());
                            requirePopupSuccess(result);
                        }
                        case "sign_contract" -> {
                            if (source.kind() != net.methanium.veiled.game.items.item.model.ItemKind.CONTRACT) {
                                throw new IllegalArgumentException("Selected item is not a contract");
                            }
                            var seal = findPopupSeal(player, session);
                            var result = session.itemOperations().signContract(player.getUUID(), payload.requestId(),
                                source.id(), seal.id(), session.currentTick());
                            requirePopupSuccess(result);
                        }
                        case "register_will" -> {
                            if (source.kind() != net.methanium.veiled.game.items.item.model.ItemKind.LAST_WILL) {
                                throw new IllegalArgumentException("Selected item is not a will");
                            }
                            UUID documentId = session.documents().documentForItem(source.id());
                            UUID recipient = session.documents().require(documentId).recipient();
                            var result = session.itemOperations().registerWill(player.getUUID(), payload.requestId(),
                                source.id(), recipient, session.phase(), session.currentTick());
                            requirePopupSuccess(result);
                        }
                        case "open_notebook" -> {
                            if (source.kind() != net.methanium.veiled.game.items.item.model.ItemKind.NOTEBOOK) {
                                throw new IllegalArgumentException("Selected item is not a notebook");
                            }
                            net.methanium.veiled.network.receiver.documents.DocumentNetworking.openNotebookPage(
                                player, session, payload.requestId(), source.id(), 0);
                        }
                        case "inspect_item" -> {
                            if (source.kind() != net.methanium.veiled.game.items.item.model.ItemKind.FINGERPRINT_POWDER
                                    || payload.targetItemId() == null || payload.targetPlayer() != null) {
                                throw new IllegalArgumentException("Choose an accessible Veiled item to inspect");
                            }
                            var result = session.itemOperations().investigate(player.getUUID(), payload.requestId(),
                                source.id(), payload.targetItemId(), session.currentTick());
                            requirePopupSuccess(result);
                            ServerPlayNetworking.send(player, new net.methanium.veiled.network.payload.gameplay.feedback.FingerprintResultPayload(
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
    }

    // Synchronizes the menu before the popup state so the client sees matching page contents.
    private static void publishPopupState(net.minecraft.server.level.ServerPlayer player,
            net.methanium.veiled.server.item.inventory.VeiledInventoryMenu menu,
            net.methanium.veiled.network.payload.inventory.PopupStatePayload state) {
        if (state == null) return;
        menu.broadcastChanges();
        ServerPlayNetworking.send(player, state);
    }

    private static net.methanium.veiled.server.item.inventory.VeiledInventoryMenu popupMenu(
            net.minecraft.server.level.ServerPlayer player, int containerId) {
        if (player.containerMenu.containerId != containerId
                || !(player.containerMenu instanceof net.methanium.veiled.server.item.inventory.VeiledInventoryMenu menu)) return null;
        return menu;
    }

    private static net.methanium.veiled.game.items.item.model.MatchItem findPopupSeal(
            net.minecraft.server.level.ServerPlayer player, GameSession session) {
        var adapter = new net.methanium.veiled.server.item.ItemStackAdapter();
        var inventory = player.getInventory();
        for (int slot = 0; slot <= net.minecraft.world.entity.player.Inventory.SLOT_OFFHAND; slot++) {
            int inventorySlot = slot == 9 ? net.minecraft.world.entity.player.Inventory.SLOT_OFFHAND : slot;
            var item = adapter.validate(inventory.getItem(inventorySlot), session.matchId().value(), session.items());
            if (item != null && item.kind() == net.methanium.veiled.game.items.item.model.ItemKind.SEAL
                    && item.location().equals(new net.methanium.veiled.game.items.item.model.ItemLocation.Held(
                        player.getUUID(), inventorySlot))) return item;
        }
        throw new IllegalArgumentException("No seal in the permitted inventory slots");
    }

    private static void requirePopupSuccess(net.methanium.veiled.game.items.item.model.ItemOperationResult result) {
        if (result.status() != net.methanium.veiled.game.items.item.model.ItemOperationResult.Status.SUCCEEDED) {
            throw new IllegalStateException("Popup action rejected: " + result.error());
        }
    }

}
