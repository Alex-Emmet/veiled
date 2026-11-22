package net.methanium.veiled.client.hosting;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayDeque;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.methanium.veiled.client.session.ClientRoomSession;
import net.methanium.veiled.client.setup.ClientRoomState;
import net.methanium.veiled.client.setup.ClientSetupSnapshotState;
import net.methanium.veiled.hosting.catalogue.archive.PackageWorkPhase;
import net.methanium.veiled.hosting.catalogue.release.MapRelease;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.map.packageio.InstalledPackageRegistry;
import net.methanium.veiled.map.packageio.PackageInUseException;
import net.methanium.veiled.network.payload.setup.map.SelectHostedMapPayload;
import net.methanium.veiled.network.payload.setup.map.SelectHostedMapPayload.Result;
import net.methanium.veiled.network.payload.setup.map.SelectionLedgerPayload;
import net.methanium.veiled.network.payload.setup.map.SelectionStamp;
import net.methanium.veiled.network.payload.setup.settings.ApplyGameSettingOverridesPayload;
import net.methanium.veiled.network.payload.setup.snapshot.ApplySetupPayload;
import net.methanium.veiled.network.payload.setup.snapshot.SetupApplyResultPayload;
import net.methanium.veiled.network.payload.setup.snapshot.SetupPatch;
import net.methanium.veiled.server.GameManager;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.hosting.HostedRoomStateStore;
import net.methanium.veiled.server.hosting.map.HostedMapService;
import net.methanium.veiled.server.presentation.MatchPacketSender;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;

@SuppressWarnings("UnstableApiUsage")
final class ManagedMapSelectionChecks {
    private final ClientGameTestContext context;
    private final MinecraftServer server;
    private final UUID owner;
    private final MapRelease release;
    private final AtomicLong clock = new AtomicLong();
    private final ArrayDeque<CustomPacketPayload> outgoing = new ArrayDeque<>();
    private final ArrayDeque<CustomPacketPayload> received = new ArrayDeque<>();
    private final AtomicReference<CompletableFuture<Result>> terminalReceipt = new AtomicReference<>(new CompletableFuture<>());
    private final ClientHostedMapSelection selection = new ClientHostedMapSelection(outgoing::add, clock::get);
    private GameManager manager;
    private HostedMapService maps;
    private Object room;
    private AtomicReference<MatchPacketSender> delivery;
    private MatchPacketSender normalDelivery;

    ManagedMapSelectionChecks(ClientGameTestContext context, MinecraftServer server, UUID owner, MapRelease release) {
        this.context = context;
        this.server = server;
        this.owner = owner;
        this.release = release;
    }

    @SuppressWarnings("unchecked")
    void run() {
        onServer(() -> {
            manager = ServerRuntime.get(server);
            maps = (HostedMapService) read(manager, "hostedMaps");
            room = read(maps, "room");
            delivery = (AtomicReference<MatchPacketSender>) read(manager, "packetSender");
            normalDelivery = delivery.get();
            delivery.set((player, payload) -> {
                if (payload instanceof Result result) {
                    if (result.kind() == Result.Kind.TERMINAL) terminalReceipt.get().complete(result);
                    received.add(payload);
                } else if (payload instanceof SelectionLedgerPayload.Discovered || payload instanceof SelectionLedgerPayload.RefreshResult) {
                    received.add(payload);
                } else {
                    normalDelivery.send(player, payload);
                }
            });
        });

        try {
            lostSelectionReceipt();
            lostRefreshReceiptAndInterveningEdit();
            lostPriorRetainedReceipt();
            uncertainCommitAcrossReconnect();
        } finally {
            onServer(() -> delivery.set(normalDelivery));
            context.runOnClient(client -> selection.clear());
        }
    }

    private void lostSelectionReceipt() {
        submit(false);
        var discover = takeOutgoing(SelectionLedgerPayload.Discover.class);
        var scope = onServer(() -> discover(currentPlayer(), discover));
        context.runOnClient(client -> selection.receive(scope));
        var command = takeOutgoing(SelectHostedMapPayload.class);
        onServer(() -> require(select(currentPlayer(), command).kind() == Result.Kind.IN_PROGRESS, "Selection was not admitted"));
        var lost = await(terminalReceipt.get());
        require(lost.terminal().status() == SetupApplyResultPayload.Status.APPLIED, "Initial selection failed");
        onServer(() -> require(received.remove() == lost, "An unexpected response preceded the lost receipt"));

        retry();
        var repeated = takeOutgoing(SelectHostedMapPayload.class);
        require(repeated == command, "Lost selection receipt changed the retry envelope");
        var replay = onServer(() -> select(currentPlayer(), repeated));
        require(replay.equals(lost), "The retry did not replay the committed receipt");
        require(onServer(() -> maps.snapshot().configRevision()) == command.expectedConfigRevision() + 1,
            "The lost receipt caused another commit");
        context.runOnClient(client -> selection.receive(replay));
        context.waitFor(client -> !selection.busy() && ClientSetupSnapshotState.revisionsCurrent());
    }

    private void lostRefreshReceiptAndInterveningEdit() {
        submit(true);
        var command = takeOutgoing(SelectHostedMapPayload.class);
        var full = onServer(() -> {
            int capacity = ledgerCapacity();
            for (int i = 1; i < capacity; i++) {
                var conflict = new SelectHostedMapPayload(command.roomEpoch(),
                    new SelectionStamp(command.stamp().scope(), command.stamp().epoch(), UUID.randomUUID()),
                    command.expectedSelectionRevision(), command.expectedConfigRevision() + 1, command.releaseId(), command.selection(), false);
                require(select(currentPlayer(), conflict).terminal().status() == SetupApplyResultPayload.Status.CONFLICT,
                    "Revision conflicts did not fill the ledger");
            }
            return select(currentPlayer(), command);
        });
        require(full.kind() == Result.Kind.REFRESH_REQUIRED, "A full window admitted a fresh command");
        context.runOnClient(client -> selection.receive(full));
        var refresh = takeOutgoing(SelectionLedgerPayload.Refresh.class);
        var lost = onServer(() -> refresh(currentPlayer(), refresh));
        require(lost.status() == SelectionLedgerPayload.RefreshResult.Status.REFRESHED, "The quiescent ledger did not refresh");

        var roomView = context.computeOnClient(client -> ClientRoomState.view());
        var edit = onServer(() -> manager.setupApplications().apply(currentPlayer(), new ApplySetupPayload(roomView.roomEpoch(),
            UUID.randomUUID(), roomView.configRevision(), roomView.editorContextRevision(), roomView.rosterRevision(),
            SetupPatch.settings(List.of(new ApplyGameSettingOverridesPayload.Change("freeDayTicks", false, "8m"))))));
        var edited = await(edit);
        require(edited.status() == SetupApplyResultPayload.Status.APPLIED && edited.configRevision() == command.expectedConfigRevision() + 1,
            "The independent authorized setup edit did not commit");

        context.runOnClient(client -> {
            var wrong = new SelectionLedgerPayload.Refresh(refresh.roomEpoch(), refresh.scope(), refresh.expectedEpoch(), UUID.randomUUID());
            selection.receive(new SelectionLedgerPayload.RefreshResult(wrong, lost.status(), lost.currentEpoch()));
            require(outgoing.isEmpty(), "An unrelated refresh receipt resubmitted the selection");
        });
        retry();
        var repeated = takeOutgoing(SelectionLedgerPayload.Refresh.class);
        require(repeated == refresh, "Lost refresh receipt changed the refresh request");
        var recovered = onServer(() -> refresh(currentPlayer(), repeated));
        require(recovered.equals(lost), "A refresh retry advanced the ledger twice");
        context.runOnClient(client -> {
            selection.receive(recovered);
            selection.receive(lost);
        });

        var fresh = takeOutgoing(SelectHostedMapPayload.class);
        require(fresh.equals(new SelectHostedMapPayload(command.roomEpoch(),
            new SelectionStamp(command.stamp().scope(), lost.currentEpoch(), command.stamp().operation()),
            command.expectedSelectionRevision(), command.expectedConfigRevision(), command.releaseId(), command.selection(), command.clearOverrides())),
            "Refresh changed the selection intent or its revision expectations");
        var conflict = onServer(() -> {
            require(select(currentPlayer(), command).kind() == Result.Kind.STALE_SCOPE, "A retired envelope reached selection");
            return select(currentPlayer(), fresh);
        });
        require(conflict.terminal().status() == SetupApplyResultPayload.Status.CONFLICT
            && conflict.terminal().configRevision() == edited.configRevision(), "The refreshed selection overwrote the intervening edit");
        context.runOnClient(client -> {
            selection.receive(conflict);
            require(!selection.busy() && outgoing.isEmpty(), "The delayed refresh receipt started extra work");
        });
        context.waitFor(client -> ClientSetupSnapshotState.revisionsCurrent());
    }

    private void lostPriorRetainedReceipt() {
        var terminal = new CompletableFuture<Result>();
        terminalReceipt.set(terminal);
        var prior = onServer(maps::snapshot);
        var priorLease = onServer(maps::source);
        var path = (Path) read(read(room, "store"), "path");
        var retained = path.resolveSibling("room.gametest-prior.json");
        var storageGate = new CompletableFuture<Void>();
        onServer(() -> ((WorldIoExecutor) read(room, "storage")).run(storageGate::join));

        try {
            var command = submitAwaitingCommit();
            var pending = onServer(() -> read(room, "pendingPersist"));
            var lease = (InstalledPackageRegistry.Lease) read(pending, "candidate");
            var originalIo = (CompletableFuture<?>) read(pending, "io");
            var cleanupFailed = new AtomicBoolean();
            onServer(() -> {
                var retainedPin = read(lease, "pin");
                var packagePin = (AutoCloseable) read(retainedPin, "pin");
                write(retainedPin, "pin", (AutoCloseable) () -> {
                    packagePin.close();
                    cleanupFailed.set(true);
                    throw new IOException("Selection cleanup fixture");
                });
            });

            Files.move(path, retained, StandardCopyOption.ATOMIC_MOVE);
            storageGate.complete(null);
            require(await(originalIo) instanceof HostedRoomStateStore.WriteResult.Unresolved, "Missing main was treated as a retained prior");
            Files.move(retained, path, StandardCopyOption.ATOMIC_MOVE);

            onServer(() -> {
                maps.tickPersistence();
                require(maps.startBlocked(), "Unresolved selection allowed match start");
                requirePinned(lease);
                write(pending, "retryAt", System.nanoTime());
            });
            var lost = await(terminal);
            onServer(() -> {
                require(received.remove() == lost, "An unexpected response preceded the lost failure receipt");
                require(!maps.startBlocked(), "Proven prior retention kept match start blocked");
            });
            require(lost.terminal().status() == SetupApplyResultPayload.Status.INVALID
                && lost.terminal().configRevision() == prior.configRevision()
                && lost.terminal().errorKey().equals("error.veiled.setup.storage_failed"),
                "Prior retention did not preserve the previous setup revision");
            retry();
            var repeated = takeOutgoing(SelectHostedMapPayload.class);
            require(repeated == command, "Lost failure receipt changed the selection command");
            var replay = onServer(() -> select(currentPlayer(), repeated));
            require(replay.equals(lost), "The prior-retained failure did not replay");
            onServer(() -> {
                require(maps.snapshot().equals(prior) && maps.source() == priorLease, "Prior retention changed the active source");
                requirePinned(priorLease);
                requireClosed(lease);
                require(cleanupFailed.get(), "The prior-retained receipt did not exercise failed lease cleanup");
            });
            context.runOnClient(client -> selection.receive(replay));
            context.waitFor(client -> !selection.busy() && ClientSetupSnapshotState.revisionsCurrent());
        } catch (IOException failure) {
            throw new AssertionError(failure);
        } finally {
            storageGate.complete(null);
            try {
                if (Files.exists(retained)) Files.move(retained, path, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException failure) {
                throw new AssertionError(failure);
            }
        }
    }

    private void uncertainCommitAcrossReconnect() {
        var storageGate = new CompletableFuture<Void>();
        onServer(() -> {
            var storage = (WorldIoExecutor) read(room, "storage");
            storage.run(storageGate::join);
        });

        try {
            var command = submitAwaitingCommit();
            var job = context.computeOnClient(client -> ClientHostedMapProgress.view().jobId());
            require(!job.equals(command.stamp().operation()) && !job.equals(command.stamp().scope()), "Public progress exposed private replay identity");
            var pending = onServer(() -> read(room, "pendingPersist"));
            var lease = (InstalledPackageRegistry.Lease) read(pending, "candidate");
            var priorLease = (InstalledPackageRegistry.Lease) read(pending, "priorSource");
            var attempt = (HostedRoomStateStore.WriteAttempt) read(pending, "attempt");
            var snapshot = attempt.candidate();
            var originalIo = (CompletableFuture<?>) read(pending, "io");

            onServer(() -> {
                write(pending, "io", CompletableFuture.completedFuture(new HostedRoomStateStore.WriteResult.Unresolved(
                    attempt.identity(), new IOException("Selection reconciliation fixture"))));
                maps.tickPersistence();
                write(pending, "retryAt", System.nanoTime() + TimeUnit.DAYS.toNanos(1));
                require(read(room, "pendingPersist") == pending, "Uncertainty discarded the accepted attempt");
                requirePinned(lease);
                requirePinned(priorLease);

                var actor = currentPlayer();
                var duplicate = select(actor, command);
                require(duplicate.kind() == Result.Kind.IN_PROGRESS && duplicate.diagnostic().equals("error.veiled.setup.storage_uncertain"),
                    "An unresolved commit did not return pending storage status");
                var request = new SelectionLedgerPayload.Refresh(command.roomEpoch(), command.stamp().scope(), command.stamp().epoch(), UUID.randomUUID());
                require(refresh(actor, request).status() == SelectionLedgerPayload.RefreshResult.Status.BUSY,
                    "Uncertain persistence allowed a ledger rotation");

                maps.retireSelectionScope(actor);
                var cookie = CommonListenerCookie.createInitial(actor.getGameProfile(), false);
                var replacement = new ServerPlayer(server, server.overworld(), cookie.gameProfile(), cookie.clientInformation());
                var players = server.getPlayerList().getPlayersByUUID();
                players.put(owner, replacement);
                try {
                    var discovery = discover(replacement, new SelectionLedgerPayload.Discover(command.roomEpoch(), UUID.randomUUID()));
                    require(!discovery.scope().equals(command.stamp().scope()), "Replacement inherited the disconnected replay scope");
                    require(select(replacement, command).kind() == Result.Kind.STALE_SCOPE, "Replacement could replay the disconnected operation");
                    var freshRefresh = new SelectionLedgerPayload.Refresh(command.roomEpoch(), discovery.scope(), discovery.epoch(), UUID.randomUUID());
                    require(refresh(replacement, freshRefresh).status() == SelectionLedgerPayload.RefreshResult.Status.BUSY,
                        "Replacement scope bypassed the room persistence barrier");
                    manager.selectHostedMap(actor, command);
                    require(received.isEmpty(), "A displaced player received a replay response");
                } finally {
                    players.put(owner, actor);
                }
            });

            context.runOnClient(client -> {
                write(selection, "owner", new ClientRoomSession.Token(-1));
                clock.addAndGet(5_000_000_000L);
                selection.retry();
                require(outgoing.isEmpty() && !selection.awaitingResult(), "The disconnected client retried a pending selection");
            });

            storageGate.complete(null);
            await(originalIo);
            onServer(() -> write(pending, "retryAt", System.nanoTime()));
            context.waitFor(client -> ClientSetupSnapshotState.revisionsCurrent()
                && ClientRoomState.view().configRevision() == snapshot.configRevision());
            onServer(() -> {
                require(maps.snapshot().equals(snapshot) && maps.source() == lease, "Reconciliation did not adopt the disconnected commit and its lease");
                requirePinned(lease);
                requireClosed(priorLease);
                require(received.isEmpty(), "Reconciliation delivered an old receipt after scope retirement");
            });
        } finally {
            storageGate.complete(null);
        }
    }

    private SelectHostedMapPayload submitAwaitingCommit() {
        submit(false);
        var command = takeOutgoing(SelectHostedMapPayload.class);
        onServer(() -> require(select(currentPlayer(), command).kind() == Result.Kind.IN_PROGRESS, "Selection was not admitted"));
        context.waitFor(client -> {
            var progress = ClientHostedMapProgress.view();
            return progress != null && progress.phase() == PackageWorkPhase.COMMITTING;
        });
        return command;
    }

    private void submit(boolean clearOverrides) {
        context.runOnClient(client -> require(selection.submit(release, clearOverrides), "Map selection was rejected by the client"));
    }

    private void retry() {
        context.runOnClient(client -> {
            clock.addAndGet(5_000_000_000L);
            selection.retry();
        });
    }

    private ServerPlayer currentPlayer() { return server.getPlayerList().getPlayer(owner); }

    private Result select(ServerPlayer player, SelectHostedMapPayload command) {
        manager.selectHostedMap(player, command);
        return Result.class.cast(received.remove());
    }

    private SelectionLedgerPayload.Discovered discover(ServerPlayer player, SelectionLedgerPayload.Discover command) {
        manager.discoverHostedMapLedger(player, command);
        return SelectionLedgerPayload.Discovered.class.cast(received.remove());
    }

    private SelectionLedgerPayload.RefreshResult refresh(ServerPlayer player, SelectionLedgerPayload.Refresh command) {
        manager.refreshHostedMapLedger(player, command);
        return SelectionLedgerPayload.RefreshResult.class.cast(received.remove());
    }

    private <T> T takeOutgoing(Class<T> type) {
        return context.computeOnClient(client -> type.cast(outgoing.remove()));
    }

    private void onServer(Runnable task) { await(CompletableFuture.runAsync(task, server)); }

    private <T> T onServer(java.util.function.Supplier<T> task) { return await(CompletableFuture.supplyAsync(task, server)); }

    private <T> T await(CompletableFuture<T> future) {
        context.waitFor(client -> future.isDone());
        return future.join();
    }

    private static void requirePinned(InstalledPackageRegistry.Lease lease) {
        lease.root();
        var packages = new InstalledPackageRegistry(PrivateHosting.packageRoot());
        try {
            packages.remove(lease.selection().archiveSha256());
        } catch (PackageInUseException pinned) {
            return;
        } catch (IOException failure) {
            throw new AssertionError(failure);
        }
        throw new AssertionError("The selected package could be removed while its source was active");
    }

    private static void requireClosed(InstalledPackageRegistry.Lease lease) {
        try {
            lease.root();
        } catch (IllegalStateException closed) {
            return;
        }
        throw new AssertionError("The settled candidate still held its package lease");
    }

    private static int ledgerCapacity() {
        try {
            return field(Class.forName("net.methanium.veiled.server.hosting.map.SelectionReplayLedger"), "CAPACITY").getInt(null);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
    }

    private static Object read(Object target, String name) {
        try {
            return field(target.getClass(), name).get(target);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
    }

    private static void write(Object target, String name, Object value) {
        try {
            field(target.getClass(), name).set(target, value);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
    }

    private static Field field(Class<?> type, String name) throws NoSuchFieldException {
        var field = type.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static void require(boolean condition, String diagnostic) {
        if (!condition) throw new AssertionError(diagnostic);
    }
}
