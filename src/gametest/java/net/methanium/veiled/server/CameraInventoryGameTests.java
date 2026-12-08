package net.methanium.veiled.server;

import net.methanium.veiled.game.items.item.model.*;
import net.methanium.veiled.server.item.inventory.*;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import com.mojang.authlib.GameProfile;
import io.netty.channel.embedded.EmbeddedChannel;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.methanium.veiled.game.items.item.transaction.ItemCommitFailureException;
import net.methanium.veiled.game.items.item.transaction.PreparedItemCompanion;
import net.methanium.veiled.game.mechanics.meeting.HandState;
import net.methanium.veiled.game.items.item.model.ItemKind;
import net.methanium.veiled.game.items.item.model.ItemLocation;
import net.methanium.veiled.game.items.item.model.MatchItem;
import net.methanium.veiled.game.items.photography.CameraState;
import net.methanium.veiled.game.items.photography.CaptureContext;
import net.methanium.veiled.game.items.photography.ExposureStatus;
import net.methanium.veiled.game.items.photography.FilmState;
import net.methanium.veiled.game.items.photography.LensState;
import net.methanium.veiled.game.items.photography.PhotographRepository;
import net.methanium.veiled.game.items.photography.UploadPreparation;
import net.methanium.veiled.game.session.state.AcousticSessionFixture;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.network.payload.gameplay.action.GameplayRequestHeader;
import net.methanium.veiled.network.payload.gameplay.action.GameplayRequestProtocol;
import net.methanium.veiled.network.payload.gameplay.feedback.ActionResultPayload;
import net.methanium.veiled.network.payload.gameplay.meeting.ToggleHandPayload;
import net.methanium.veiled.network.payload.photography.CameraCapturePayload;
import net.methanium.veiled.network.payload.photography.CameraCaptureRejectedPayload;
import net.methanium.veiled.network.payload.photography.CameraExposurePayload;
import net.methanium.veiled.network.payload.photography.CancelCameraExposurePayload;
import net.methanium.veiled.network.payload.photography.PhotographOutcome;
import net.methanium.veiled.network.payload.photography.PhotographResultPayload;
import net.methanium.veiled.network.payload.photography.PhotographStatusRequestPayload;
import net.methanium.veiled.server.connection.network.ParticipantNetworkRuntime;
import net.methanium.veiled.server.item.ItemStackAdapter;
import net.methanium.veiled.server.item.inventory.VeiledInventoryMenu;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.methanium.veiled.game.items.item.ItemPopupCommand;
import net.methanium.veiled.game.items.item.transaction.ItemRequestIds;
import net.methanium.veiled.network.payload.inventory.BeginItemThrowPayload;
import net.methanium.veiled.network.payload.inventory.FinishItemThrowPayload;

public final class CameraInventoryGameTests {
    @GameTest
    public void cameraCancellationAfterReplayExpiryRejectsPrunedExposureAndKeepsSavedResult(GameTestHelper helper) {
        var manager = ServerRuntime.get(helper.getLevel().getServer());
        var spawn = new PositionRegion(0, 80, 0, 0, 0, 1);
        try (var owner = connectedPlayer(manager, "CaptureExpiry");
                var match = new ObserverTestMatch(manager, helper.getLevel(), spawn, List.of(owner.player().getUUID()))) {
            var player = owner.player();
            manager.participantNetwork().join(player, owner.connection());
            var session = match.session;
            var operations = session.itemOperations();
            var photography = session.photography();
            UUID actor = player.getUUID();
            UUID camera = equipCaptureCamera(session, player);
            long tick = session.currentTick();
            long issuedAt = ItemRequestIds.nowMillis();
            var context = new CaptureContext(tick, session.phase(), player.level().dimension().identifier().toString(),
                player.getX(), player.getY(), player.getZ(), player.getYRot(), player.getXRot(), null);

            var saved = operations.beginExposure(actor, ItemRequestIds.createAt(issuedAt), camera, 35, false, () -> context);
            var upload = (UploadPreparation.Start) operations.prepareUpload(actor, saved.exposureId(), tick);
            helper.assertTrue(photography.acceptStoredImage(upload.reservation(),
                new PhotographRepository.StoredPhoto("committed-before-expiry", 1), tick), "The first exposure must accept its image");
            operations.commitStoredExposure(actor, saved.exposureId(), tick);
            var pending = operations.beginExposure(actor, ItemRequestIds.createAt(issuedAt), camera, 35, false, () -> context);
            operations.expireCaptureRequests(issuedAt + 120_000);
            helper.assertTrue(photography.exposure(pending.exposureId()).status() == ExposureStatus.RESERVED,
                "The active exposure must survive request retirement");

            var matchId = session.matchId().value();
            player.connection.handleCustomPayload(new ServerboundCustomPayloadPacket(
                new CancelCameraExposurePayload(matchId, pending.exposureId())));
            helper.assertFalse(owner.channel().outboundMessages().stream().anyMatch(message ->
                message instanceof ClientboundCustomPayloadPacket packet && packet.payload() instanceof ActionResultPayload),
                "Cancellation must reply with an exposure result");
            var rejected = nextPayload(owner.channel(), PhotographResultPayload.class);
            helper.assertTrue(rejected.exposureId().equals(pending.exposureId()) && rejected.outcome() == PhotographOutcome.REJECTED,
                "Cancellation of an expired capture must report rejection");
            try {
                photography.exposure(pending.exposureId());
                throw new AssertionError("Cancellation left an unowned record");
            } catch (IllegalArgumentException unknownExposure) {
                helper.assertTrue("Unknown exposure".equals(unknownExposure.getMessage()), "The cancelled record must be pruned");
            }

            player.connection.handleCustomPayload(new ServerboundCustomPayloadPacket(
                new PhotographStatusRequestPayload(matchId, saved.exposureId())));
            var recovered = nextPayload(owner.channel(), PhotographResultPayload.class);
            helper.assertTrue(recovered.exposureId().equals(saved.exposureId()) && recovered.outcome() == PhotographOutcome.SAVED,
                "Expiry must preserve the committed exposure's recovery response");
        }
        helper.succeed();
    }

    @GameTest
    public void cameraCaptureRetryUsesOriginalReservationAndAuthenticatedOwner(GameTestHelper helper) {
        var level = helper.getLevel();
        var manager = ServerRuntime.get(level.getServer());
        var origin = helper.absolutePos(net.minecraft.core.BlockPos.ZERO);
        var spawn = new PositionRegion(origin.getX(), origin.getY(), origin.getZ(), 0, 0, 1);
        try (var owner = connectedPlayer(manager, "CaptureOwner");
                var outsider = connectedPlayer(manager, "CaptureOther");
                var match = new ObserverTestMatch(manager, level, spawn, List.of(owner.player().getUUID()))) {
            var network = manager.participantNetwork();
            network.join(owner.player(), owner.connection());
            network.join(outsider.player(), outsider.connection());
            var session = match.session;
            var player = owner.player();
            UUID actor = player.getUUID();
            UUID camera = equipCaptureCamera(session, player);
            player.startUsingItem(InteractionHand.MAIN_HAND);
            var request = new CameraCapturePayload(session.matchId().value(), ItemRequestIds.create(), camera, 35, false);
            player.connection.handleCustomPayload(new ServerboundCustomPayloadPacket(request));
            var first = nextPayload(owner.channel(), CameraExposurePayload.class);

            var original = session.itemOperations().beginExposure(actor, request.requestId(), camera, 35, false, () -> {
                throw new AssertionError("The capture packet failed to reserve an exposure");
            }).context();
            player.stopUsingItem();
            player.getInventory().setItem(0, ItemStack.EMPTY);
            player.setYRot(original.yaw() + 38);
            AcousticSessionFixture.phase(session, MatchPhase.NIGHT_SELECTION);

            player.connection.handleCustomPayload(new ServerboundCustomPayloadPacket(request));
            helper.assertTrue(first.equals(nextPayload(owner.channel(), CameraExposurePayload.class)),
                "Capture retry must use the original exposure without requiring the camera again");
            outsider.player().connection.handleCustomPayload(new ServerboundCustomPayloadPacket(request));
            var rejected = nextPayload(outsider.channel(), CameraCaptureRejectedPayload.class);
            helper.assertTrue(rejected.requestId().equals(request.requestId()), "Nonparticipants must not obtain the reservation");

            var photography = session.photography();
            var upload = (UploadPreparation.Start) photography.prepareUpload(actor, first.exposureId(), session.currentTick());
            helper.assertTrue(photography.acceptStoredImage(upload.reservation(),
                new PhotographRepository.StoredPhoto("test-image", 1), session.currentTick()), "Image storage must succeed");
            assertCaptureReplay(helper, owner, request, first, PhotographOutcome.PROCESSING);

            session.itemOperations().commitStoredExposure(actor, first.exposureId(), session.currentTick());
            assertCaptureReplay(helper, owner, request, first, PhotographOutcome.SAVED);
            var committed = photography.exposure(first.exposureId());
            helper.assertTrue(committed.status() == ExposureStatus.COMMITTED, "Replay must leave the original exposure committed");
            session.items().moveFromSystem(committed.cassetteId(), new ItemLocation.Held(actor, 3), session.currentTick());
            photography.onNightStarted(session.currentTick() + 1);
            var photo = photography.developedPhoto(actor, committed.cassetteId());
            helper.assertTrue(photo.captureTick() == original.tick() && photo.phase().equals(MatchPhase.FREE_DAY.name())
                && photo.yaw() == original.yaw(), "The resulting photo must use the original capture context");

            manager.recordItemCommitFault(session, new ItemCommitFailureException(new IllegalStateException("Injected item fault")));
            player.connection.handleCustomPayload(new ServerboundCustomPayloadPacket(request));
            helper.assertFalse(owner.channel().outboundMessages().stream().anyMatch(message ->
                message instanceof ClientboundCustomPayloadPacket packet && packet.payload() instanceof CameraExposurePayload),
                "A faulted match must not grant an exposure before rejecting the request");
            helper.assertTrue(nextPayload(owner.channel(), CameraCaptureRejectedPayload.class).requestId().equals(request.requestId()),
                "A faulted match must reject capture reconciliation");
        }
        helper.succeed();
    }

    private static void assertCaptureReplay(GameTestHelper helper, CaptureConnection owner, CameraCapturePayload request,
            CameraExposurePayload exposure, PhotographOutcome outcome) {
        owner.player().connection.handleCustomPayload(new ServerboundCustomPayloadPacket(request));
        helper.assertTrue(exposure.equals(nextPayload(owner.channel(), CameraExposurePayload.class)),
            "Capture reconciliation must identify the original exposure");
        var status = nextPayload(owner.channel(), PhotographResultPayload.class);
        helper.assertTrue(status.exposureId().equals(exposure.exposureId()) && status.outcome() == outcome,
            "Capture reconciliation must report the canonical status");
    }

    private static UUID equipCaptureCamera(GameSession session, ServerPlayer player) {
        var items = session.items();
        var camera = items.create(ItemKind.CAMERA, new ItemLocation.Held(player.getUUID(), 0), 0, 0);
        var lens = items.create(ItemKind.LENS, new ItemLocation.Contained(camera.id(), 0), 0, 0);
        var film = items.create(ItemKind.FILM_COLOR, new ItemLocation.Contained(camera.id(), 1), 0, 0);
        var photography = session.photography();
        photography.registerCamera(new CameraState(camera.id(), 35));
        photography.installLens(camera.id(), lens.id(), new LensState(28, 50));
        photography.installFilm(camera.id(), film.id(), FilmState.Type.COLOR);
        player.getInventory().setItem(0, new ItemStackAdapter().create(camera));
        return camera.id();
    }

    private static CaptureConnection connectedPlayer(GameManager manager, String name) {
        var server = manager.server;
        var cookie = CommonListenerCookie.createInitial(new GameProfile(UUID.randomUUID(), name), false);
        var player = new ServerPlayer(server, server.overworld(), cookie.gameProfile(), cookie.clientInformation());
        var connection = new Connection(PacketFlow.SERVERBOUND);
        var channel = new EmbeddedChannel(connection);
        server.getPlayerList().placeNewPlayer(connection, player, cookie);
        manager.connections.pendingConnections.remove(player.getUUID());
        return new CaptureConnection(player, connection, channel);
    }

    private record CaptureConnection(ServerPlayer player, Connection connection, EmbeddedChannel channel) implements AutoCloseable {
        @Override public void close() {
            player.level().getServer().getPlayerList().remove(player);
            channel.finishAndReleaseAll();
        }
    }

    @GameTest
    public void itemCommitFaultClosesTheReceiptAndOnlyFaultsTheOriginatingMatch(GameTestHelper helper) {
        var level = helper.getLevel();
        var server = level.getServer();
        var manager = ServerRuntime.get(server);
        var client = connectedPlayer(manager, "ItemCommitFault");
        var player = client.player();
        var connection = client.connection();
        var channel = client.channel();
        var spawn = new PositionRegion(0, 80, 0, 0, 0, 1);
        var participants = List.of(player.getUUID());

        try (client) {
            GameSession retired;
            ItemCommitFailureException lateFault;
            try (var original = new ObserverTestMatch(manager, level, spawn, participants)) {
                retired = original.session;
                try {
                    failAfterPublication(retired);
                    throw new AssertionError("Injected commit returned successfully");
                } catch (ItemCommitFailureException failure) {
                    lateFault = failure;
                }
            }

            try (var replacement = new ObserverTestMatch(manager, level, spawn, participants)) {
                var active = manager.matchRuntime.active();
                try {
                    var current = replacement.session;
                    manager.recordItemCommitFault(retired, lateFault);
                    helper.assertTrue(manager.healthyMatch(current), "A late item fault must leave the replacement healthy");

                    var network = new ParticipantNetworkRuntime();
                    network.join(player, connection);
                    network.tick(server, current);
                    network.tick(server, current);
                    var window = nextPayload(channel, GameplayRequestProtocol.Window.class);
                    var header = new GameplayRequestHeader(window.nonce(), 1, window.matchId(), window.token(),
                        window.round(), window.phase());
                    var payload = new ToggleHandPayload(header, HandState.UP);
                    network.submit(server, player, current, ParticipantNetworkRuntime.Traffic.PRIVATE, header,
                        ToggleHandPayload.CODEC, payload, "item_commit_fault", () -> failAfterPublication(current));

                    var receipt = nextPayload(channel, GameplayRequestProtocol.Receipt.class);
                    helper.assertTrue(receipt.status() == GameplayRequestProtocol.Status.FAULTED && receipt.retryTicks() == 0,
                        "Partial publication must produce a terminal fault receipt");
                    helper.assertTrue(!manager.healthyMatch(current)
                        && current.matchId().value().equals(manager.matchRuntime.faultedMatchId()),
                        "The owner of the faulted commit must become unhealthy");

                    network.submit(server, player, current, ParticipantNetworkRuntime.Traffic.PRIVATE, header,
                        ToggleHandPayload.CODEC, payload, "item_commit_fault",
                        () -> { throw new AssertionError("Retried a faulted command"); });
                    helper.assertTrue(receipt.equals(nextPayload(channel, GameplayRequestProtocol.Receipt.class)),
                        "A second delivery must return the existing fault receipt");
                } finally {
                    manager.matchRuntime.retire(manager.matchRuntime.retirementReceipt(active));
                }
            }
        }
        helper.succeed();
    }

    private static void failAfterPublication(GameSession session) {
        var items = session.items();
        var transaction = items.beginTransaction();
        transaction.create(new MatchItem(UUID.randomUUID(), ItemKind.NOTEBOOK, session.matchId().value(),
            new ItemLocation.Consumed(), 0, 0));
        items.commit(transaction, 1, new PreparedItemCompanion() {
            @Override public void validateCurrent() {}
            @Override public void applyPrepared() { throw new IllegalStateException("Injected item apply failure"); }
        });
    }

    private static <P> P nextPayload(EmbeddedChannel channel, Class<P> type) {
        Object message;
        while ((message = channel.readOutbound()) != null) {
            if (message instanceof ClientboundCustomPayloadPacket packet && type.isInstance(packet.payload())) {
                return type.cast(packet.payload());
            }
            io.netty.util.ReferenceCountUtil.release(message);
        }
        throw new AssertionError("Did not receive " + type.getSimpleName());
    }

    @GameTest
    public void transformedBatchAcknowledgesCurrentPhysicalRepresentations(GameTestHelper helper) {
        var level = helper.getLevel();
        var server = level.getServer();
        var manager = ServerRuntime.get(server);
        var player = ObserverTestMatch.player(manager, "ItemReconciliation");
        var pos = helper.absolutePos(new net.minecraft.core.BlockPos(1, 2, 1));
        var spawn = new PositionRegion(pos.getX() + .5, pos.getY(), pos.getZ() + .5, 0, 0, 1);
        var groundEntity = new ItemEntity(level, spawn.x(), spawn.y(), spawn.z(), new ItemStack(Items.STICK));
        try (var match = new ObserverTestMatch(manager, level, spawn, List.of(player.getUUID()))) {
            var session = match.session;
            var items = session.items();
            UUID owner = player.getUUID();
            var inventory = player.getInventory();
            inventory.clearContent();
            var stacks = new ItemStackAdapter();

            var cameraCase = items.create(ItemKind.CAMERA_CASE, new ItemLocation.Held(owner, 0), 0, 0);
            var camera = items.create(ItemKind.CAMERA, new ItemLocation.Contained(cameraCase.id(), 0), 0, 0);
            var film = items.create(ItemKind.FILM_BW, new ItemLocation.Contained(camera.id(), 1), 20, 0);
            var refreshed = items.create(ItemKind.CROWBAR, new ItemLocation.Held(owner, 1), 5, 0);
            var restored = items.create(ItemKind.LOCKPICK, new ItemLocation.Held(owner, 2), 10, 0);
            var occupied = items.create(ItemKind.LOCKPICK, new ItemLocation.Held(owner, 3), 10, 0);
            var offline = items.create(ItemKind.LOCKPICK, new ItemLocation.Held(UUID.randomUUID(), 0), 10, 0);
            var cursor = items.create(ItemKind.CROWBAR, new ItemLocation.Cursor(owner, player.containerMenu.containerId), 5, 0);
            var ground = items.create(ItemKind.CROWBAR, new ItemLocation.Ground(groundEntity.getUUID()), 5, 0);
            inventory.setItem(0, stacks.create(cameraCase));
            inventory.setItem(1, stacks.create(refreshed));
            inventory.setItem(3, new ItemStack(Items.STICK));
            inventory.setItem(4, stacks.create(refreshed));
            inventory.setItem(5, stacks.create(film));
            player.containerMenu.setCarried(stacks.create(cursor));
            groundEntity.setItem(stacks.create(ground));
            level.addFreshEntity(groundEntity);
            items.apply(List.of(new ItemMutation.SetUses(refreshed.id(), 4), new ItemMutation.SetUses(restored.id(), 9),
                new ItemMutation.SetUses(film.id(), 19), new ItemMutation.SetUses(cursor.id(), 4),
                new ItemMutation.SetUses(ground.id(), 4)), 1);

            Set<UUID> represented = session.host().synchronizeTransformedItems(session,
                Set.of(refreshed.id(), restored.id(), occupied.id(), offline.id(), camera.id(), film.id(), cursor.id(), ground.id()));
            helper.assertTrue(represented.equals(Set.of(refreshed.id(), restored.id(), camera.id(), film.id(), cursor.id(), ground.id())),
                "The batch must acknowledge exactly the current physical representations and contained items");
            helper.assertTrue(inventory.getItem(4).isEmpty() && inventory.getItem(5).isEmpty() && inventory.getItem(3).is(Items.STICK),
                "Reconciliation must clear duplicate and nested stacks and preserve the occupied slot");
            helper.assertTrue(stacks.inspectCurrent(inventory.getItem(1), session.matchId().value(), items).item().equals(items.require(refreshed.id()))
                    && stacks.inspectCurrent(inventory.getItem(2), session.matchId().value(), items).item().equals(items.require(restored.id()))
                    && stacks.inspectCurrent(player.containerMenu.getCarried(), session.matchId().value(), items).item().equals(items.require(cursor.id()))
                    && stacks.inspectCurrent(groundEntity.getItem(), session.matchId().value(), items).item().equals(items.require(ground.id())),
                "Acknowledged physical stacks must have their committed revisions");
        } finally {
            groundEntity.discard();
            server.getPlayerList().remove(player);
        }
        helper.succeed();
    }

    @GameTest
    public void attachmentTransfersPreservePopupAndAuthoritativeLocations(GameTestHelper helper) {
        var manager = ServerRuntime.get(helper.getLevel().getServer());
        var player = ObserverTestMatch.player(manager, "CameraInventory");
        try (var match = new ObserverTestMatch(manager, helper.getLevel(),
                new PositionRegion(0, 80, 0, 0, 0, 1), List.of(player.getUUID()))) {
            var items = match.session.items();
            UUID owner = player.getUUID();
            var camera = items.create(ItemKind.CAMERA, new ItemLocation.Held(owner, 0), 0, 0);
            var lensA = items.create(UUID.randomUUID(), "veiled:lens_standard", new ItemLocation.Contained(camera.id(), 0), 0, 0);
            var lensB = items.create(UUID.randomUUID(), "veiled:lens_telephoto", new ItemLocation.Held(owner, 1), 0, 0);
            var invalid = items.create(ItemKind.DOCUMENT_FOLDER, new ItemLocation.Held(owner, 3), 0, 0);
            var photography = match.session.photography();
            photography.registerCamera(new CameraState(camera.id(), 35));
            photography.registerLens(lensA.id(), 28, 50);
            photography.registerLens(lensB.id(), 50, 100);
            var stacks = new ItemStackAdapter();
            player.getInventory().setItem(0, stacks.create(camera));
            player.getInventory().setItem(1, stacks.create(lensB));
            player.getInventory().setItem(3, stacks.create(invalid));
            var menu = new VeiledInventoryMenu(7, player.getInventory(), match.session, owner, UUID.randomUUID());
            player.containerMenu = menu;
            menu.openPopup(player, camera.id(), 0);
            UUID popup = menu.popupSessionId();
            long generation = menu.popupGeneration();
            helper.assertTrue(menu.currentPopupState().containerSlots().equals(List.of(0, 1, 2))
                    && menu.currentPopupState().pageCount() == 1,
                "The camera popup must project the catalogue's lens, film and flash slots on one page");

            menu.clicked(VeiledInventoryMenu.POPUP_START, 0, ContainerInput.PICKUP, player);
            helper.assertTrue(items.require(lensA.id()).location().equals(new ItemLocation.Cursor(owner, 7)),
                "Removing the lens must move its authoritative identity to the cursor");
            helper.assertTrue(items.require(lensA.id()).revision() == lensA.revision() + 1,
                "Removing the lens must advance its revision");
            menu.clicked(2, 0, ContainerInput.PICKUP, player);
            helper.assertTrue(items.require(lensA.id()).location().equals(new ItemLocation.Held(owner, 2)),
                "Putting the old lens away must commit a held location");
            menu.clicked(1, 0, ContainerInput.PICKUP, player);
            helper.assertTrue(items.require(lensB.id()).location().equals(new ItemLocation.Cursor(owner, 7)),
                "Picking up the replacement must commit a cursor location");
            menu.clicked(VeiledInventoryMenu.POPUP_START, 0, ContainerInput.PICKUP, player);
            helper.assertTrue(items.require(lensB.id()).location().equals(new ItemLocation.Contained(camera.id(), 0))
                    && items.require(lensB.id()).revision() == lensB.revision() + 2 && menu.getCarried().isEmpty(),
                "Installing the replacement must commit the attachment and settle the cursor");
            helper.assertTrue(menu.matchesPopup(popup, generation), "Attachment transfers must retain the same popup session");

            menu.clicked(0, 0, ContainerInput.PICKUP, player);
            menu.clicked(2, 0, ContainerInput.SWAP, player);
            helper.assertTrue(items.require(camera.id()).equals(camera), "Pickup and swap must not move the popup source");
            menu.clicked(2, 4, ContainerInput.SWAP, player);
            helper.assertTrue(items.require(lensA.id()).location().equals(new ItemLocation.Held(owner, 4)),
                "An ordinary hotbar swap must remain available");
            menu.clicked(3, 0, ContainerInput.PICKUP, player);
            var before = items.require(invalid.id());
            var attachmentBefore = items.require(lensB.id());
            var popupBefore = menu.currentPopupState();
            menu.clicked(VeiledInventoryMenu.POPUP_START, 0, ContainerInput.PICKUP, player);
            helper.assertTrue(items.require(invalid.id()).equals(before)
                    && items.require(lensB.id()).equals(attachmentBefore) && menu.matchesPopup(popup, generation)
                    && menu.currentPopupState().equals(popupBefore),
                "An invalid attachment must preserve the cursor, attachment, revisions and popup");
            menu.clicked(VeiledInventoryMenu.POPUP_START + 1, 0, ContainerInput.PICKUP, player);
            helper.assertTrue(items.require(invalid.id()).equals(before) && menu.currentPopupState().equals(popupBefore),
                "A wrong-category film slot must reject the folder without changing popup state");
            menu.clicked(3, 0, ContainerInput.PICKUP, player);
            menu.openPopup(player, invalid.id(), 3);
            helper.assertTrue(menu.isPopupOpen() && menu.popupSourceItemId().equals(invalid.id())
                    && !popup.equals(menu.popupSessionId()), "Right-clicking another container must replace the popup");
            checkFolderPages(helper, items, menu, player, invalid.id());
            var current = menu.currentPopupState();
            helper.assertTrue(current.equals(menu.openPopup(player, invalid.id(), 3)) && menu.currentPopupState().equals(current),
                "Opening the already-open container must keep its popup and generation");
            menu.closePopup();
            helper.assertTrue(!menu.isPopupOpen(), "An explicit close must close the popup");
            menu.removed(player);
            player.containerMenu = player.inventoryMenu;
        } finally {
            manager.server.getPlayerList().remove(player);
        }
        helper.succeed();
    }

    @GameTest
    public void inventoryInspectionAuthorizesOnlyAccessibleTargets(GameTestHelper helper) {
        var level = helper.getLevel();
        var manager = ServerRuntime.get(level.getServer());
        var player = ObserverTestMatch.player(manager, "InspectionTargets");
        var pos = helper.absolutePos(new net.minecraft.core.BlockPos(1, 2, 1));
        var spawn = new PositionRegion(pos.getX() + .5, pos.getY(), pos.getZ() + .5, 0, 0, 1);
        player.teleportTo(spawn.x(), spawn.y(), spawn.z());
        var remoteEntity = new ItemEntity(level, spawn.x() + 24, spawn.y(), spawn.z(), new ItemStack(Items.STICK));
        var localEntity = new ItemEntity(level, spawn.x() + 1, spawn.y(), spawn.z(), new ItemStack(Items.STICK));
        UUID owner = player.getUUID();
        try (var match = new ObserverTestMatch(manager, level, spawn, List.of(owner))) {
            var session = match.session;
            var stacks = new ItemStackAdapter();
            var items = session.items();
            var inventory = player.getInventory();
            inventory.clearContent();
            var powder = items.create(ItemKind.FINGERPRINT_POWDER, new ItemLocation.Held(owner, 0), 3, 0);
            var held = items.create(ItemKind.CROWBAR, new ItemLocation.Held(owner, 3), 5, 0);
            var foreign = items.create(ItemKind.CROWBAR, new ItemLocation.Held(UUID.randomUUID(), 0), 5, 0);
            var remote = items.create(ItemKind.CROWBAR, new ItemLocation.Ground(remoteEntity.getUUID()), 5, 0);
            var local = items.create(ItemKind.CROWBAR, new ItemLocation.Ground(localEntity.getUUID()), 5, 0);
            inventory.setItem(0, stacks.create(powder));
            inventory.setItem(3, stacks.create(held));
            inventory.setItem(4, stacks.create(foreign));
            remoteEntity.setItem(stacks.create(remote));
            localEntity.setItem(stacks.create(local));
            level.addFreshEntity(remoteEntity);
            level.addFreshEntity(localEntity);
            var menu = new VeiledInventoryMenu(7, inventory, session, owner, UUID.randomUUID());
            player.containerMenu = menu;
            menu.openPopup(player, powder.id(), 0);

            helper.assertTrue(InventoryInspectionTargets.authorize(player, session, menu, remote.id()) == null,
                "A known remote ground target must not be authorized through the inventory");
            helper.assertTrue(InventoryInspectionTargets.authorize(player, session, menu, foreign.id()) == null,
                "Another player's held item must not be authorized");
            var rejected = session.itemOperations().applyPopup(owner, ItemRequestIds.create(),
                new ItemPopupCommand.Inspect(powder.id(), remote.id(), remote.revision()), () -> inspection(session,
                    InventoryInspectionTargets.authorize(player, session, menu, remote.id())));
            helper.assertTrue(rejected.error() == ItemOperationResult.ItemError.INVALID_TARGET && rejected.affectedItems().isEmpty()
                    && items.require(powder.id()).equals(powder),
                "A remote inspection must be rejected without consuming powder or returning custody history");

            var authorized = InventoryInspectionTargets.authorize(player, session, menu, held.id());
            helper.assertTrue(authorized != null && authorized.revision() == held.revision(),
                "A current inventory-slot target must be authorized at its current revision");
            items.apply(List.of(new ItemMutation.SetUses(held.id(), 4)), 1);
            helper.assertTrue(InventoryInspectionTargets.authorize(player, session, menu, held.id()) == null,
                "A stale target stack must not be authorized");
            var stale = session.itemOperations().applyPopup(owner, ItemRequestIds.create(),
                new ItemPopupCommand.Inspect(powder.id(), held.id(), held.revision()), () -> inspection(session, authorized));
            helper.assertTrue(stale.error() == ItemOperationResult.ItemError.STALE_REVISION, "A stale target revision must be rejected");

            inventory.setItem(3, stacks.create(items.require(held.id())));
            var current = items.require(held.id());
            var inspected = session.itemOperations().applyPopup(owner, ItemRequestIds.create(),
                new ItemPopupCommand.Inspect(powder.id(), held.id(), current.revision()), () -> inspection(session,
                    InventoryInspectionTargets.authorize(player, session, menu, held.id())));
            helper.assertTrue(inspected.error() == null && items.require(powder.id()).remainingUses() == 2,
                "A current inventory-slot inspection must succeed and spend one use");

            inventory.setItem(0, stacks.create(items.require(powder.id())));
            helper.assertTrue(net.methanium.veiled.network.receiver.photography.FingerprintNetworking.investigate(player, localEntity,
                    net.minecraft.world.InteractionHand.MAIN_HAND) && items.require(powder.id()).remainingUses() == 1,
                "A local physical inspection must still succeed");

            inventory.setItem(1, inventory.getItem(0));
            inventory.setItem(0, ItemStack.EMPTY);
            helper.assertTrue(menu.validatedPopupSource(player) == null, "A moved popup source must no longer validate");

            var replacement = new VeiledInventoryMenu(7, inventory, session, owner, UUID.randomUUID());
            helper.assertTrue(!replacement.matches(menu.menuKey()), "A replacement menu with the same container ID must not match");
            player.containerMenu = replacement;
            helper.assertTrue(InventoryInspectionTargets.authorize(player, session, menu, current.id()) == null,
                "A replaced menu must not authorize targets");

            var folder = items.create(ItemKind.DOCUMENT_FOLDER, new ItemLocation.Held(owner, 5), 0, 0);
            items.create(ItemKind.LETTER, new ItemLocation.Contained(folder.id(), 0), 0, 0);
            inventory.setItem(5, stacks.create(folder));
            replacement.openPopup(player, folder.id(), 5);
            helper.assertTrue(replacement.popupCellHolds(VeiledInventoryMenu.POPUP_START, folder, new ItemLocation.Contained(folder.id(), 0))
                    && !replacement.popupCellHolds(VeiledInventoryMenu.POPUP_START, folder, new ItemLocation.Contained(folder.id(), 1)),
                "Popup cells must match the exact source container cell on the current page");
            player.containerMenu = player.inventoryMenu;
        } finally {
            remoteEntity.discard();
            localEntity.discard();
            level.getServer().getPlayerList().remove(player);
        }
        helper.succeed();
    }

    private static ItemPopupCommand.Context inspection(net.methanium.veiled.game.session.state.GameSession session,
            ItemPopupCommand.TargetAuthorization target) {
        return new ItemPopupCommand.Context(session.phase(), session.round(), session.currentTick(), Set.of(), null, target);
    }

    // Delayed arrivals are covered at the admission boundary; this keeps the active match within one tick.
    @GameTest
    public void throwRetriesKeepTheFirstStartAndFinishArrival(GameTestHelper helper) {
        var level = helper.getLevel();
        var manager = ServerRuntime.get(level.getServer());
        var player = ObserverTestMatch.player(manager, "ThrowTiming");
        var pos = helper.absolutePos(new net.minecraft.core.BlockPos(1, 2, 1));
        var spawn = new PositionRegion(pos.getX() + .5, pos.getY(), pos.getZ() + .5, 0, 0, 1);
        var throwsService = new net.methanium.veiled.server.item.physical.MatchThrowService();
        UUID owner = player.getUUID();
        UUID nonce = UUID.randomUUID();
        try (var match = new ObserverTestMatch(manager, level, spawn, List.of(owner))) {
            UUID matchId = match.session.matchId().value();
            player.teleportTo(spawn.x(), spawn.y(), spawn.z());
            player.getInventory().clearContent();
            player.getInventory().setSelectedSlot(0);
            player.getInventory().setItem(0, new ItemStack(Items.STICK, 2));

            throwsService.cancel(player, matchId, 4);
            helper.assertTrue(!throwsService.begin(player, new BeginItemThrowPayload(nonce, ItemRequestIds.create(), matchId, 4, 0)),
                "A begin delayed past its release must not start a charge");
            helper.assertTrue(!throwsService.captureFinish(player,
                    new FinishItemThrowPayload(nonce, ItemRequestIds.create(), matchId, 5, false)),
                "A finish without an admitted begin must not create a charged throw");
            var begin = new BeginItemThrowPayload(nonce, ItemRequestIds.create(), matchId, 5, 0);
            var finish = new FinishItemThrowPayload(nonce, ItemRequestIds.create(), matchId, 5, false);
            helper.assertTrue(throwsService.begin(player, begin) && throwsService.captureFinish(player, finish),
                "A valid begin and its first finish arrival must be recorded");
            long started = throwsService.startedTick(owner);
            long received = throwsService.finishTick(owner);
            helper.assertTrue(throwsService.begin(player, begin) && throwsService.startedTick(owner) == started
                    && throwsService.finishTick(owner) == received,
                "A duplicate begin must keep the original record instead of restarting the charge");
            helper.assertTrue(!throwsService.begin(player, new BeginItemThrowPayload(nonce, begin.operationId(), matchId, 5, 1)),
                "A changed slot must not reuse the throw token");
            helper.assertTrue(throwsService.captureFinish(player, finish) && throwsService.finishTick(owner) == received,
                "A duplicate finish must keep the first receipt tick");
            helper.assertTrue(!throwsService.captureFinish(player, new FinishItemThrowPayload(nonce, ItemRequestIds.create(), matchId, 5, true)),
                "A different finish for a recorded token must be rejected");
            boolean thrown = throwsService.finish(player, finish);
            helper.assertTrue(thrown, "The captured finish must execute once");
            helper.assertTrue(throwsService.startedTick(owner) == -1 && !throwsService.finish(player, finish),
                "A repeated finish must not throw again");
        } finally {
            level.getServer().getPlayerList().remove(player);
        }
        helper.succeed();
    }

    private static void checkFolderPages(GameTestHelper helper, net.methanium.veiled.game.items.item.transaction.ItemService items,
            VeiledInventoryMenu menu, net.minecraft.server.level.ServerPlayer player, UUID folder) {
        var last = items.create(ItemKind.LETTER, new ItemLocation.Contained(folder, 29), 0, 0);
        var first = menu.currentPopupState();
        helper.assertTrue(first.pageCount() == 5 && first.containerSlots().equals(List.of(0, 1, 2, 3, 4, 5)),
            "The folder popup must derive five six-cell pages from its thirty container slots");
        helper.assertTrue(menu.changePopupPage(player, first.popupSessionId(), first.generation(), 5) == null
                && menu.currentPopupState().equals(first), "A page past the end must be rejected without side effects");
        helper.assertTrue(menu.changePopupPage(player, first.popupSessionId(), first.generation() - 1, 4) == null
                && menu.currentPopupState().equals(first), "A stale generation must not change the page");
        var lastPage = menu.changePopupPage(player, first.popupSessionId(), first.generation(), 4);
        helper.assertTrue(lastPage != null && lastPage.page() == 4 && lastPage.generation() == first.generation() + 1
                && lastPage.containerSlots().equals(List.of(24, 25, 26, 27, 28, 29)),
            "The final page must map visible cells to absolute slots 24 through 29");
        helper.assertTrue(menu.popupSlot(5).isActive() && !menu.popupSlot(5).getItem().isEmpty()
                && last.id().toString().equals(menu.popupSlot(5).getItem().get(net.methanium.veiled.item.VeiledItems.ITEM_INSTANCE)),
            "The final visible cell must project the item in absolute slot 29");
        menu.clicked(VeiledInventoryMenu.POPUP_START + 5, 0, ContainerInput.PICKUP, player);
        helper.assertTrue(items.require(last.id()).location().equals(new ItemLocation.Cursor(player.getUUID(), menu.containerId)),
            "Clicking the final cell must take the item from absolute slot 29");
        menu.clicked(VeiledInventoryMenu.POPUP_START + 5, 0, ContainerInput.PICKUP, player);
        helper.assertTrue(items.require(last.id()).location().equals(new ItemLocation.Contained(folder, 29)),
            "Returning the item must restore absolute slot 29");
    }
}
