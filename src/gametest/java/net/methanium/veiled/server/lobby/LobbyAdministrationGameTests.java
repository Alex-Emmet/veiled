package net.methanium.veiled.server.lobby;

import com.mojang.authlib.GameProfile;
import java.util.UUID;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.methanium.veiled.fixtures.LobbyTestConnection;
import net.methanium.veiled.fixtures.OperatorElevation;
import net.methanium.veiled.network.payload.setup.room.LobbyActionPayload;
import net.methanium.veiled.network.payload.setup.room.LobbyActionResultPayload.Acknowledge;
import net.methanium.veiled.network.payload.setup.room.LobbyActionResultPayload.Status;
import net.methanium.veiled.network.view.setup.room.LobbyActionToken;
import net.methanium.veiled.network.view.setup.room.LobbyAdminAction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity.RemovalReason;

public final class LobbyAdministrationGameTests {
    @GameTest(maxTicks = 60)
    public void recoveryReceiptsFollowTheCurrentConnectionAndAuthority(GameTestHelper helper) {
        var fixture = new Fixture(helper);
        var current = fixture.service.assess().token();
        var olderInstallation = new LobbyActionToken(current.roomEpoch(), UUID.randomUUID(),
            current.preparationGeneration(), current.actionRevision());
        var olderRoom = new LobbyActionToken(UUID.randomUUID(), current.installationId(),
            current.preparationGeneration(), current.actionRevision());
        helper.startSequence().thenExecute(() -> fixture.check(() -> {
            fixture.execute(new LobbyActionPayload(UUID.randomUUID(), current, LobbyAdminAction.RETRY_PREPARATION), Status.FORBIDDEN);
            helper.assertTrue(fixture.recovery.scheduled == 0, "A participant cannot schedule lobby recovery");
            fixture.elevation.grant(fixture.server, fixture.player);
        })).thenExecuteAfter(5, () -> fixture.check(() -> {
            fixture.execute(new LobbyActionPayload(UUID.randomUUID(), olderInstallation, LobbyAdminAction.RETRY_PREPARATION), Status.STALE_CONTEXT);
        })).thenExecuteAfter(5, () -> fixture.check(() -> {
            fixture.execute(new LobbyActionPayload(UUID.randomUUID(), olderRoom, LobbyAdminAction.RETRY_PREPARATION), Status.STALE_CONTEXT);
        })).thenExecuteAfter(5, () -> fixture.check(() -> {
            fixture.recovery.generation++;
            fixture.execute(new LobbyActionPayload(UUID.randomUUID(), current, LobbyAdminAction.RETRY_PREPARATION), Status.STALE_CONTEXT);
            helper.assertTrue(fixture.recovery.scheduled == 0, "Stale room, installation and preparation tokens cannot schedule work");
        })).thenExecuteAfter(5, () -> fixture.check(() -> {
            fixture.acceptedRequest = fixture.newRequest(UUID.randomUUID());
            fixture.execute(fixture.acceptedRequest, Status.ACCEPTED);
            helper.assertTrue(fixture.recovery.scheduled == 1, "The current administrator can schedule recovery");
        })).thenExecuteAfter(5, () -> fixture.check(() -> {
            fixture.execute(fixture.acceptedRequest, Status.ACCEPTED);
            helper.assertTrue(fixture.recovery.scheduled == 1, "A receipt replay cannot schedule recovery again");
        })).thenExecuteAfter(5, () -> fixture.check(() -> {
            fixture.execute(new LobbyActionPayload(fixture.acceptedRequest.operationId(), fixture.acceptedRequest.expected(),
                LobbyAdminAction.RECHECK_PREPARATION), Status.STALE_CONTEXT);
        })).thenExecuteAfter(5, () -> fixture.check(() -> {
            var original = fixture.player;
            fixture.player = fixture.server.getPlayerList().respawn(original, true, RemovalReason.CHANGED_DIMENSION);
            helper.assertTrue(fixture.player != original && fixture.player.connection == original.connection,
                "Respawn must replace the player while preserving the connection");
            fixture.service.acknowledge(original, fixture.ack(fixture.acceptedRequest));
            fixture.execute(fixture.acceptedRequest, Status.ACCEPTED);
            helper.assertTrue(fixture.recovery.scheduled == 1 && fixture.service.pendingReceipts() == 1,
                "The replacement player can replay the connection's receipt");
        })).thenExecuteAfter(5, () -> fixture.check(() -> {
            fixture.previous = fixture.player;
            fixture.connection.channel().close().syncUninterruptibly();
            fixture.service.disconnected(fixture.profile.id());
            helper.assertTrue(fixture.service.pendingReceipts() == 0, "A closed connection must free receipt capacity before acknowledgment");
            fixture.connection.close();
            fixture.connection = LobbyTestConnection.join(fixture.server, fixture.profile);
            fixture.player = fixture.connection.player();
            fixture.execute(fixture.acceptedRequest, Status.STALE_CONTEXT);
        })).thenExecuteAfter(5, () -> fixture.check(() -> {
            var request = fixture.newRequest(fixture.acceptedRequest.operationId());
            fixture.execute(request, Status.ACCEPTED);
            fixture.service.acknowledge(fixture.previous, fixture.ack(request));
            fixture.service.disconnected(fixture.profile.id());
            helper.assertTrue(fixture.service.pendingReceipts() == 1, "An old acknowledgment or disconnect cannot erase a new receipt");
            fixture.service.acknowledge(fixture.player, fixture.ack(request));
            helper.assertTrue(fixture.service.pendingReceipts() == 0 && fixture.recovery.scheduled == 2,
                "Only the owning connection can acknowledge the new operation");
            fixture.close();
        })).thenSucceed();
    }

    private static final class Fixture implements AutoCloseable {
        private final GameTestHelper helper;
        private final MinecraftServer server;
        private final GameProfile profile = new GameProfile(UUID.randomUUID(), "LobbyRecovery");
        private final OperatorElevation elevation = new OperatorElevation();
        private final Recovery recovery = new Recovery();
        private final LobbyAdministrationService service;
        private LobbyTestConnection connection;
        private ServerPlayer player;
        private ServerPlayer previous;
        private LobbyActionPayload acceptedRequest;

        Fixture(GameTestHelper helper) {
            this.helper = helper;
            server = helper.getLevel().getServer();
            service = new LobbyAdministrationService(server, recovery, UUID.randomUUID(), () -> false);
            connection = LobbyTestConnection.join(server, profile);
            player = connection.player();
        }

        LobbyActionPayload newRequest(UUID operation) {
            return new LobbyActionPayload(operation, service.assess().token(), LobbyAdminAction.RETRY_PREPARATION);
        }

        Acknowledge ack(LobbyActionPayload payload) {
            return new Acknowledge(payload.operationId(), service.roomEpoch());
        }

        void execute(LobbyActionPayload request, Status expected) {
            var response = service.execute(player, request);
            helper.assertTrue(response != null && response.status() == expected,
                "Expected " + expected + " for " + request.action() + ", received " + response);
        }

        void check(Runnable assertion) {
            try {
                assertion.run();
            } catch (Exception | AssertionError failure) {
                close();
                throw failure;
            }
        }

        @Override public void close() {
            elevation.restore(server);
            connection.close();
        }
    }

    private static final class Recovery implements LobbyAdministrationService.RecoveryActions {
        private final UUID installation = UUID.randomUUID();
        private long generation = 1;
        private int scheduled;

        @Override public LobbyStatus lifecycleStatus() {
            return new LobbyStatus(LobbyStatus.Lifecycle.RETRY_WAIT, "installed", null, null,
                PublicLobbyCoordinator.Stability.NOT_OBSERVED, null, generation);
        }

        @Override public UUID installationId() { return installation; }
        @Override public boolean canRetryPreparation() { return true; }
        @Override public boolean canRecheckPreparation() { return false; }
        @Override public boolean canReconcileFinalization() { return false; }

        @Override public boolean retryPreparation(long expectedGeneration) {
            if (generation != expectedGeneration) return false;
            scheduled++;
            generation++;
            return true;
        }

        @Override public boolean recheckPreparation(long generation) { throw new AssertionError("Unexpected recheck"); }

        @Override public boolean requestReconciliation(UUID installationId) {
            throw new AssertionError("Unexpected finalization request");
        }

        @Override public PublicLobbyCoordinator.FinalizationStatus finalizationStatus() {
            return PublicLobbyCoordinator.FinalizationStatus.PENDING;
        }
    }
}
