package net.methanium.veiled.network.receiver.inventory;

import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Function;
import net.fabricmc.fabric.api.menu.v1.ExtendedMenuProvider;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.game.items.document.DocumentRecord;
import net.methanium.veiled.game.items.item.ItemPopupCommand;
import net.methanium.veiled.game.items.item.model.ItemKind;
import net.methanium.veiled.game.items.item.model.ItemLocation;
import net.methanium.veiled.game.items.item.model.ItemOperationResult;
import net.methanium.veiled.game.items.item.model.MatchItem;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.network.payload.gameplay.feedback.FingerprintResultPayload;
import net.methanium.veiled.network.payload.inventory.BeginItemThrowPayload;
import net.methanium.veiled.network.payload.inventory.CancelInventoryOpeningPayload;
import net.methanium.veiled.network.payload.inventory.CancelItemThrowPayload;
import net.methanium.veiled.network.payload.inventory.ChangeItemPopupPagePayload;
import net.methanium.veiled.network.payload.inventory.CloseItemPopupPayload;
import net.methanium.veiled.network.payload.inventory.FinishItemThrowPayload;
import net.methanium.veiled.network.payload.inventory.InteractGroundItemPayload;
import net.methanium.veiled.network.payload.inventory.InventoryMenuKey;
import net.methanium.veiled.network.payload.inventory.InventoryOperationResultPayload;
import net.methanium.veiled.network.payload.inventory.InventoryOperationResultPayload.Outcome;
import net.methanium.veiled.network.payload.inventory.PopupActionPayload;
import net.methanium.veiled.network.payload.inventory.PopupStatePayload;
import net.methanium.veiled.network.payload.inventory.RequestVeiledInventoryPayload;
import net.methanium.veiled.network.payload.inventory.SetActiveItemPopupPayload;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.connection.network.InventoryReplayableHandler;
import net.methanium.veiled.server.item.ItemStackAdapter;
import net.methanium.veiled.server.item.inventory.InventoryInspectionTargets;
import net.methanium.veiled.server.item.inventory.ObserverInventoryMenu;
import net.methanium.veiled.server.item.inventory.VeiledInventoryMenu;
import net.methanium.veiled.server.item.physical.GroundItemInteractionService;
import net.methanium.veiled.server.item.physical.MatchPhysicalAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;

/** Revalidates the current menu, popup and physical context before each fresh inventory operation. */
public final class InventoryOperationController {
    private InventoryOperationController() {}

    public static InventoryReplayableHandler<RequestVeiledInventoryPayload> openHandler() {
        return handler(RequestVeiledInventoryPayload::nonce, RequestVeiledInventoryPayload.CODEC, (player, payload) -> {
            var manager = ServerRuntime.get(player.level().getServer());
            var session = manager.session();
            if (!manager.playerInputsAllowed(session) || !session.matchId().value().equals(payload.matchId())) return Outcome.STALE;
            session.requireParticipant(player.getUUID());
            player.openMenu(new ExtendedMenuProvider<UUID>() {
                @Override public UUID getScreenOpeningData(ServerPlayer owner) { return payload.requestId(); }

                @Override public Component getDisplayName() { return Component.translatable("screen.veiled.main"); }

                @Override public net.minecraft.world.inventory.AbstractContainerMenu createMenu(int containerId, Inventory inventory,
                        net.minecraft.world.entity.player.Player owner) {
                    return new VeiledInventoryMenu(containerId, inventory, session, owner.getUUID(), payload.requestId());
                }
            });
            return Outcome.COMPLETED;
        });
    }

    public static InventoryReplayableHandler<CancelInventoryOpeningPayload> cancelHandler() {
        return handler(CancelInventoryOpeningPayload::nonce, CancelInventoryOpeningPayload.CODEC, (player, payload) -> {
            var key = payload.menu();
            if (player.containerMenu instanceof VeiledInventoryMenu menu && menu.matches(key)) {
                player.doCloseContainer();
            } else if (player.containerMenu instanceof ObserverInventoryMenu menu && menu.containerId == key.containerId()
                    && key.openingRequestId().equals(menu.openingData().requestId())
                    && key.matchId().equals(menu.openingData().matchId())) {
                player.doCloseContainer();
            }
            return Outcome.COMPLETED;
        });
    }

    public static InventoryReplayableHandler<SetActiveItemPopupPayload> popupOpenHandler() {
        return popupHandler(SetActiveItemPopupPayload::nonce, SetActiveItemPopupPayload.CODEC, SetActiveItemPopupPayload::menu,
            (player, payload) -> {
                var menu = currentMenu(player, payload.menu());
                // A client without the current popup payload cannot display page state, so it never opens one.
                if (menu == null || menu.popupGeneration() != payload.expectedGeneration()) return Outcome.STALE;
                if (!ServerPlayNetworking.canSend(player, PopupStatePayload.TYPE)) return Outcome.rejected("error.veiled.inventory.rejected");
                return menu.openPopup(player, payload.itemId(), payload.sourceMenuSlot()) == null
                    ? Outcome.rejected("error.veiled.inventory.rejected") : Outcome.COMPLETED;
            });
    }

    public static InventoryReplayableHandler<ChangeItemPopupPagePayload> popupPageHandler() {
        return popupHandler(ChangeItemPopupPagePayload::nonce, ChangeItemPopupPagePayload.CODEC, ChangeItemPopupPagePayload::menu,
            (player, payload) -> {
                var menu = currentMenu(player, payload.menu());
                if (menu == null || !menu.matchesPopup(payload.popupSessionId(), payload.generation())) return Outcome.STALE;
                return menu.changePopupPage(player, payload.popupSessionId(), payload.generation(), payload.page()) == null
                    ? Outcome.rejected("error.veiled.inventory.rejected") : Outcome.COMPLETED;
            });
    }

    public static InventoryReplayableHandler<CloseItemPopupPayload> popupCloseHandler() {
        return popupHandler(CloseItemPopupPayload::nonce, CloseItemPopupPayload.CODEC, CloseItemPopupPayload::menu,
            (player, payload) -> {
                var menu = currentMenu(player, payload.menu());
                if (menu != null && menu.matchesPopup(payload.popupSessionId(), payload.generation())) menu.closePopup();
                return Outcome.COMPLETED;
            });
    }

    public static InventoryReplayableHandler<PopupActionPayload> popupActionHandler() {
        return new InventoryReplayableHandler<>(PopupActionPayload::nonce, PopupActionPayload.CODEC, (player, payload) -> true,
            InventoryOperationController::executePopupAction, InventoryOperationController::publishPopupAction);
    }

    public static InventoryReplayableHandler<InteractGroundItemPayload> groundHandler() {
        return handler(InteractGroundItemPayload::nonce, InteractGroundItemPayload.CODEC, (player, payload) -> {
            var manager = ServerRuntime.find(player.level().getServer());
            GameSession session = manager == null ? null : manager.session();
            if (session == null || !session.matchId().value().equals(payload.matchId())) return Outcome.STALE;
            return switch (new GroundItemInteractionService().interact(manager, session, player, payload)) {
                case APPLIED -> Outcome.COMPLETED;
                case NO_CHANGE -> Outcome.STALE;
                case REJECTED -> Outcome.rejected("error.veiled.inventory.rejected");
            };
        });
    }

    public static InventoryReplayableHandler<BeginItemThrowPayload> throwBeginHandler() {
        return handler(BeginItemThrowPayload::nonce, BeginItemThrowPayload.CODEC, (player, payload) -> {
            var manager = ServerRuntime.find(player.level().getServer());
            return manager != null && manager.itemThrows().begin(player, payload)
                ? Outcome.COMPLETED : Outcome.rejected("error.veiled.inventory.rejected");
        });
    }

    public static InventoryReplayableHandler<FinishItemThrowPayload> throwFinishHandler() {
        return new InventoryReplayableHandler<>(FinishItemThrowPayload::nonce, FinishItemThrowPayload.CODEC,
            (player, payload) -> {
                var manager = ServerRuntime.find(player.level().getServer());
                return manager != null && manager.itemThrows().captureFinish(player, payload);
            },
            (player, payload) -> {
                var manager = ServerRuntime.find(player.level().getServer());
                return manager != null && manager.itemThrows().finish(player, payload)
                    ? Outcome.COMPLETED : Outcome.rejected("error.veiled.inventory.rejected");
            },
            InventoryReplayableHandler::sendResult);
    }

    public static InventoryReplayableHandler<CancelItemThrowPayload> throwCancelHandler() {
        return handler(CancelItemThrowPayload::nonce, CancelItemThrowPayload.CODEC, (player, payload) -> {
            var manager = ServerRuntime.find(player.level().getServer());
            if (manager != null) manager.itemThrows().cancel(player, payload.matchId(), payload.token());
            return Outcome.COMPLETED;
        });
    }

    private static Outcome executePopupAction(ServerPlayer player, PopupActionPayload payload) {
        var menu = currentMenu(player, payload.menu());
        if (payload.action() == PopupActionPayload.Action.READ_DOCUMENT) {
            net.methanium.veiled.network.receiver.documents.PhysicalDocumentNetworking.read(player, menu, payload);
            return Outcome.COMPLETED;
        }
        var manager = ServerRuntime.get(player.level().getServer());
        var session = manager.session();
        if (session == null) return Outcome.STALE;

        // A committed item operation answers before any current source, phase or material check.
        var recorded = session.itemOperations().recordedResult(player.getUUID(), payload.requestId());
        if (recorded != null) return outcome(recorded);
        if (menu == null || !menu.matchesPopup(payload.popupSessionId(), payload.generation())) return Outcome.STALE;
        if (!MatchPhysicalAccess.mutation(manager, session, player)) return Outcome.rejected("error.veiled.inventory.rejected");
        var source = menu.validatedPopupSource(player);
        if (source == null) return Outcome.STALE;

        if (payload.action() == PopupActionPayload.Action.OPEN_NOTEBOOK) {
            if (source.kind() != ItemKind.NOTEBOOK) return Outcome.rejected("error.veiled.item.invalid_target");
            net.methanium.veiled.network.receiver.documents.DocumentNetworking.openNotebookPage(
                player, session, payload.requestId(), source.id(), 0);
            return Outcome.COMPLETED;
        }

        ItemPopupCommand command = switch (payload.action()) {
            case MAKE_LETTER -> new ItemPopupCommand.SealDocument(source.id(), DocumentRecord.Kind.LETTER, payload.targetPlayer());
            case MAKE_CONTRACT -> new ItemPopupCommand.SealDocument(source.id(), DocumentRecord.Kind.CONTRACT, payload.targetPlayer());
            case MAKE_WILL -> new ItemPopupCommand.SealDocument(source.id(), DocumentRecord.Kind.LAST_WILL, payload.targetPlayer());
            case SEND_LETTER -> new ItemPopupCommand.SendLetter(source.id(), payload.targetPlayer());
            case SIGN_CONTRACT -> new ItemPopupCommand.SignContract(source.id());
            case REGISTER_WILL -> new ItemPopupCommand.RegisterWill(source.id());
            case INSPECT_ITEM -> payload.targetItemId() == null || payload.targetPlayer() != null ? null
                : new ItemPopupCommand.Inspect(source.id(), payload.targetItemId(), payload.expectedTargetRevision());
            case OPEN_NOTEBOOK, READ_DOCUMENT -> throw new IllegalStateException("Read actions are not item mutations");
        };
        if (command == null) return Outcome.rejected("error.veiled.item.invalid_target");
        return outcome(session.itemOperations().applyPopup(player.getUUID(), payload.requestId(), command,
            () -> freshContext(player, session, menu, command)));
    }

    // Server-owned match state and materials, built only for a fresh invocation on the server thread.
    private static ItemPopupCommand.Context freshContext(ServerPlayer player, GameSession session, VeiledInventoryMenu menu,
            ItemPopupCommand command) {
        var living = session.players().stream().filter(GamePlayer::alive).map(GamePlayer::id)
            .collect(java.util.stream.Collectors.toSet());
        UUID seal = command instanceof ItemPopupCommand.SealDocument || command instanceof ItemPopupCommand.SignContract
            ? findHeldSeal(player, session) : null;
        var target = command instanceof ItemPopupCommand.Inspect inspect
            ? InventoryInspectionTargets.authorize(player, session, menu, inspect.targetItem()) : null;
        return new ItemPopupCommand.Context(session.phase(), session.round(), session.currentTick(), living, seal, target);
    }

    private static UUID findHeldSeal(ServerPlayer player, GameSession session) {
        var adapter = new ItemStackAdapter();
        var inventory = player.getInventory();
        for (int slot = 0; slot <= 9; slot++) {
            int inventorySlot = slot == 9 ? Inventory.SLOT_OFFHAND : slot;
            MatchItem item = adapter.validate(inventory.getItem(inventorySlot), session.matchId().value(), session.items());
            if (item != null && item.kind() == ItemKind.SEAL
                    && item.location().equals(new ItemLocation.Held(player.getUUID(), inventorySlot))) return item.id();
        }
        return null;
    }

    // Each step is idempotent, so a replay repairs a representation or delivery that failed after the commit.
    private static void publishPopupAction(ServerPlayer player, PopupActionPayload payload, InventoryOperationResultPayload result,
            boolean replay) {
        var manager = ServerRuntime.find(player.level().getServer());
        var session = manager == null ? null : manager.session();
        boolean mutation = payload.action() != PopupActionPayload.Action.READ_DOCUMENT
            && payload.action() != PopupActionPayload.Action.OPEN_NOTEBOOK;
        if (session != null && mutation && result.status() == InventoryOperationResultPayload.Status.COMPLETED) {
            session.host().reconcileMatchInventory(session, player.getUUID());
            var menu = currentMenu(player, payload.menu());
            if (menu != null) {
                if (menu.matchesPopup(payload.popupSessionId(), payload.generation())) ServerPlayNetworking.send(player, menu.closePopup());
                menu.broadcastChanges();
            }
            var recorded = session.itemOperations().recordedResult(player.getUUID(), payload.requestId());
            if (payload.action() == PopupActionPayload.Action.INSPECT_ITEM && recorded != null) {
                ServerPlayNetworking.send(player, new FingerprintResultPayload(session.matchId().value(), payload.targetItemId(),
                    recorded.affectedItems()));
            }
        }
        ServerPlayNetworking.send(player, result);
    }

    private static Outcome outcome(ItemOperationResult result) {
        return result.status() == ItemOperationResult.Status.SUCCEEDED ? Outcome.COMPLETED
            : Outcome.rejected("error.veiled.item." + result.error().name().toLowerCase(java.util.Locale.ROOT));
    }

    private static VeiledInventoryMenu currentMenu(ServerPlayer player, InventoryMenuKey key) {
        return player.containerMenu instanceof VeiledInventoryMenu menu && menu.matches(key) ? menu : null;
    }

    private static <P extends CustomPacketPayload> InventoryReplayableHandler<P> handler(Function<P, UUID> nonce,
            StreamCodec<RegistryFriendlyByteBuf, P> codec, BiFunction<ServerPlayer, P, Outcome> execute) {
        return new InventoryReplayableHandler<>(nonce, codec, (player, payload) -> true, execute, InventoryReplayableHandler::sendResult);
    }

    // Popup replies carry the current snapshot so a stale or replayed request resynchronizes the menu.
    private static <P extends CustomPacketPayload> InventoryReplayableHandler<P> popupHandler(Function<P, UUID> nonce,
            StreamCodec<RegistryFriendlyByteBuf, P> codec, Function<P, InventoryMenuKey> key,
            BiFunction<ServerPlayer, P, Outcome> execute) {
        return new InventoryReplayableHandler<>(nonce, codec, (player, payload) -> true, execute, (player, payload, result, replay) -> {
            var menu = currentMenu(player, key.apply(payload));
            if (menu != null) {
                menu.broadcastChanges();
                ServerPlayNetworking.send(player, menu.currentPopupState());
            }
            ServerPlayNetworking.send(player, result);
        });
    }
}
