package net.methanium.veiled.client.navigation;

import net.methanium.veiled.client.session.*;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.client.diagnostics.ClientDiagnostics;
import net.methanium.veiled.config.persistence.ConfigStore;
import net.methanium.veiled.debug.client.DiagnosticFailurePoint;
import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;
import net.methanium.veiled.network.payload.cartography.*;
import net.methanium.veiled.network.payload.documents.*;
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
import net.methanium.veiled.network.payload.inventory.*;
import net.methanium.veiled.network.payload.match.*;
import net.methanium.veiled.network.payload.photography.*;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.minecraft.client.Minecraft;

public final class NavigationGraphReceiver {
    private static final int MAX_TRANSFER_ATTEMPTS = 3;
    private static final int TRANSFER_TIMEOUT_TICKS = 400;
    private static final int CAPACITY_RETRY_TICKS = 40;
    private enum AssetState { ABSENT, CACHE_LOOKUP, WAITING_CACHE_CAPACITY, WAITING_TRANSFER_CAPACITY, RECEIVING, DECODING, READY, UNAVAILABLE }
    public enum Failure { CAPACITY, TIMEOUT, INVALID_ARTIFACT, LOCAL_STORAGE, TRANSPORT }

    private static final WorldIoExecutor worker = new WorldIoExecutor("Veiled-Client-Artifact", 4);
    private static final ClientNavigationSettings settings = new ClientNavigationSettings(worker,
        ConfigStore::loadNavigationSettings, () -> {
            if (!Minecraft.getInstance().isSameThread()) {
                throw new IllegalStateException("Navigation settings updated outside the client thread");
            }
        }, failure -> ClientDiagnostics.error(DiagnosticFailurePoint.NAVIGATION_ARTIFACT, failure));
    private static final NavigationAccounting accounting = new NavigationAccounting();
    private static final ClientNavigationCache cache = new ClientNavigationCache(
        net.fabricmc.loader.api.FabricLoader.getInstance().getGameDir().resolve("cache/veiled/navigation"),
        accounting, ConfigStore::loadNavigationCacheBudget);
    private static NavigationManifestPayload manifest;
    private static NavigationFragmentAssembler transfer;
    private static ClientNavigationPages pageTransfers;
    private static int ticks, retryAt, retries;
    private static AssetState assetState = AssetState.ABSENT;
    private static Failure assetFailure;
    private static WorldIoExecutor.CancellableSubmission<LoadedNavigationArtifact> activeDecode;
    private static LoadedNavigationArtifact decoded;
    private static final DecodeCompletions completions = new DecodeCompletions();

    record DecodeCompletion(long generation, WorldIoExecutor.CancellableSubmission<LoadedNavigationArtifact> submission,
            SpatialWorkOwner owner, NavigationManifestPayload manifest,
            LoadedNavigationArtifact artifact, Throwable failure, boolean cacheRead) {
        void discard() { if (artifact != null) artifact.close(); }
    }

    static final class DecodeCompletions {
        private final java.util.ArrayDeque<DecodeCompletion> ready = new java.util.ArrayDeque<>();
        private long generation;
        private boolean stopped;

        synchronized long generation() { return generation; }
        synchronized DecodeCompletion poll() { return ready.pollFirst(); }

        synchronized void publish(DecodeCompletion completion) {
            if (stopped || completion.generation() != generation) completion.discard();
            else ready.add(completion);
        }

        synchronized void invalidate() {
            generation++;
            ready.forEach(DecodeCompletion::discard);
            ready.clear();
        }

        synchronized void stop() {
            stopped = true;
            invalidate();
        }
    }

    private static NavigationAccessPayload pendingAccess;
    private static ClientNavigationAccessParts pagedAccess;
    private static long connectionEpoch;
    private static boolean stopping;
    private static java.util.concurrent.CompletableFuture<Void> shutdown;
    private record PageRetirement(ClientNavigationPages owner, java.util.concurrent.CompletableFuture<Void> settled) {}
    private static final java.util.concurrent.ConcurrentLinkedQueue<PageRetirement> retiredPages = new java.util.concurrent.ConcurrentLinkedQueue<>();
    public static NavigationAccounting.Usage usage() { return accounting.usage(); }

    private NavigationGraphReceiver() {}
    static NavigationSettings settings() { return settings.current(); }
    static void reloadSettings() { settings.requestReload(); }
    static ClientNavigationService.Status status() {
        return switch (assetState) {
            case ABSENT, READY -> ClientNavigationService.Status.NONE;
            case UNAVAILABLE -> ClientNavigationService.Status.UNAVAILABLE;
            default -> ClientNavigationService.Status.LOADING;
        };
    }

    static Failure failure() { return assetFailure; }

    public static void register() {
        ClientLifecycleEvents.CLIENT_STARTED.register(client -> settings.requestReload());
        net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback.EVENT.register((dispatcher, registries) -> {
            var commands = net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal("veiled-client-performance");
            commands.then(net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal("reset").executes(context -> {
                net.methanium.veiled.debug.performance.PerformanceRegistry.shared.reset();
                context.getSource().sendFeedback(net.minecraft.network.chat.Component.translatable("command.veiled.client_performance.reset"));
                return 1;
            }));
            commands.then(net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal("export").executes(context -> {
                var snapshot = net.methanium.veiled.debug.performance.PerformanceRegistry.shared.snapshot();
                var directory = net.fabricmc.loader.api.FabricLoader.getInstance().getGameDir().resolve("debug/veiled/performance-client");
                worker.supplyTimed(PerformanceStage.NAVIGATION_ARTIFACT_WRITE,
                    () -> net.methanium.veiled.debug.performance.PerformanceReportWriter.write(directory, snapshot))
                    .whenComplete((path, failure) -> Minecraft.getInstance().execute(() -> {
                        if (failure == null) context.getSource().sendFeedback(net.minecraft.network.chat.Component.translatable("command.veiled.client_performance.report", path.toString()));
                        else context.getSource().sendError(net.minecraft.network.chat.Component.translatable("command.veiled.client_performance.export_failed"));
                    }));
                return 1;
            }));
            dispatcher.register(commands);
        });
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(NavigationManifestPayload.TYPE,
            (payload, context) -> context.client().execute(() -> receive(payload)));
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(NavigationGraphFragmentPayload.TYPE,
            (payload, context) -> context.client().execute(() -> fragment(payload)));
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(NavigationReadFailurePayload.TYPE,
            (payload, context) -> context.client().execute(() -> {
                if (pageTransfers != null && sameManifest(payload.matchId(), payload.contextSequence(), payload.hash()))
                    pageTransfers.readFailed(payload, ticks);
            }));
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(NavigationAccessPayload.TYPE,
            (payload, context) -> context.client().execute(() -> {
                if (!attached(payload.matchId(), payload.contextSequence())) return;
                if (manifest != null && !manifest.hash().equals(payload.graphHash())) return;
                if (payload.paged()) {
                    receivePagedAccess(payload);
                    return;
                }
                if (manifest != null && manifest.paged()) return;
                if (pendingAccess != null && pendingAccess.graphHash().equals(payload.graphHash()) && pendingAccess.revision() >= payload.revision()) return;
                pendingAccess = payload;
                if (manifest != null && assetState == AssetState.READY) applyAccess(ClientNavigationService.portalCount());
            }));
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (stopping) return;
            settings.tick();
            ticks++;
            drainCompletions();

            if (decoded != null && manifest != null) install(manifest, decoded);
            if (pageTransfers != null && current(manifest) && pageTransfers.tick(ticks))
                ClientNavigationService.assetsReady(client, pageTransfers);
            if (manifest == null || !current(manifest) || activeDecode != null || ticks < retryAt) return;
            switch (assetState) {
                case CACHE_LOOKUP, WAITING_CACHE_CAPACITY -> loadCurrent();
                case RECEIVING, WAITING_TRANSFER_CAPACITY -> request();
                default -> {}
            }
        });
        // Let the route search see decoded pages on the tick that installs them.
        ClientNavigationService.register();
    }
    private static void receive(NavigationManifestPayload next) {
        if (stopping) return;
        if (!attached(next.matchId(), next.contextSequence())) return;
        var context = net.methanium.veiled.client.session.ClientSpatialState.context();
        if (!context.dimension().equals(next.dimension()) || context.navigationRevision() != next.revision()) return;
        if (next.equals(manifest)) return;
        var access = pendingAccess;
        var pagesAccess = pagedAccess;
        clear();
        manifest = next;
        if (access != null && access.graphHash().equals(next.hash()) && access.contextSequence() == next.contextSequence()) pendingAccess = access;
        if (pagesAccess != null && pagesAccess.matches(next)) pagedAccess = pagesAccess;
        connectionEpoch = net.methanium.veiled.client.session.ClientSpatialState.connectionEpoch();
        if (next.paged()) {
            try {
                pageTransfers = new ClientNavigationPages(next, accounting, worker, cache);
                ClientNavigationService.installPaged(next, pageTransfers, accounting);
                assetState = AssetState.READY;
                applyPagedAccess();
            } catch (java.io.IOException failure) {
                unavailable(classify(failure), failure);
            }
            return;
        }
        assetState = AssetState.CACHE_LOOKUP;
        loadCurrent();
    }

    private static void loadCurrent() {
        var owner = SpatialWorkOwner.capture(Minecraft.getInstance());
        if (owner == null) return;
        var current = manifest;
        assetState = AssetState.CACHE_LOOKUP;
        submit(current, owner, cancellation -> cache.load(current.hash(), cancellation), null);
    }

    private static void request() {
        if (transfer != null) transfer.close();
        transfer = null;
        if (retries == MAX_TRANSFER_ATTEMPTS) {
            unavailable(Failure.TIMEOUT, null);
            return;
        }

        try {
            transfer = new NavigationFragmentAssembler(Math.toIntExact(manifest.length()), manifest.fragments(),
                accounting, ClientNavigationCache.LEGACY_ENCODED_BUDGET);
        } catch (java.io.IOException | IllegalArgumentException failure) {
            if (busy(failure)) {
                assetState = AssetState.WAITING_TRANSFER_CAPACITY;
                retryAt = ticks + CAPACITY_RETRY_TICKS;
            } else {
                unavailable(classify(failure), failure);
            }
            return;
        }

        retries++;
        retryAt = ticks + TRANSFER_TIMEOUT_TICKS;
        assetState = AssetState.RECEIVING;
        try {
            ClientPlayNetworking.send(new NavigationGraphRequestPayload(manifest.matchId(), manifest.contextSequence(), manifest.hash()));
        } catch (RuntimeException failure) {
            unavailable(Failure.TRANSPORT, failure);
        }
    }

    private static Failure classify(Throwable failure) {
        return switch (failure) {
            case java.util.concurrent.RejectedExecutionException ignored -> Failure.CAPACITY;
            case NavigationCapacityException ignored -> Failure.CAPACITY;
            case InvalidNavigationArtifactException ignored -> Failure.INVALID_ARTIFACT;
            case IllegalArgumentException ignored -> Failure.INVALID_ARTIFACT;
            default -> Failure.LOCAL_STORAGE;
        };
    }

    private static boolean busy(Throwable failure) {
        return failure instanceof java.util.concurrent.RejectedExecutionException
            || failure instanceof NavigationCapacityException capacity && capacity.reason() == NavigationCapacityException.Reason.BUSY;
    }

    private static void unavailable(Failure reason, Throwable failure) {
        if (transfer != null) transfer.close();
        transfer = null;
        assetState = AssetState.UNAVAILABLE;
        assetFailure = reason;
        if (failure != null) {
            net.methanium.veiled.Veiled.LOGGER.warn("Navigation artifact unavailable", failure);
            ClientDiagnostics.error(DiagnosticFailurePoint.NAVIGATION_ARTIFACT, failure);
        }
    }

    @FunctionalInterface
    private interface DecodeOperation {
        LoadedNavigationArtifact run(IoCancellation cancellation) throws java.io.IOException;
    }

    private static void submit(NavigationManifestPayload current, SpatialWorkOwner owner,
            DecodeOperation operation, NavigationFragmentAssembler assembler) {
        long requestGeneration = completions.generation();
        var cancellation = new IoCancellation();
        var work = worker.submitCancellableTimed(PerformanceStage.NAVIGATION_ARTIFACT_READ,
            () -> operation.run(cancellation), cancellation::request, artifact -> {
                if (artifact != null) artifact.close();
            });
        activeDecode = work;
        work.cleanupFinished().whenComplete((ignored, failure) -> {
            if (failure != null) net.methanium.veiled.Veiled.LOGGER.warn("Navigation decode cleanup failed", failure);
        });
        work.workerFinished().whenComplete((ignored, failure) -> {
            if (assembler != null) assembler.close();
            work.completion().whenComplete((artifact, error) -> completions.publish(
                new DecodeCompletion(requestGeneration, work, owner, current, artifact, error, assembler == null)));
        });
    }

    private static void drainCompletions() {
        while (true) {
            var completion = completions.poll();
            if (completion == null) return;
            var artifact = completion.artifact();
            if (activeDecode != completion.submission()) {
                completion.discard();
                continue;
            }
            activeDecode = null;
            if (!completion.owner().current() || !current(completion.manifest())) {
                completion.discard();
                if (current(completion.manifest())) assetState = AssetState.CACHE_LOOKUP;
                continue;
            }
            Throwable failure = completion.failure();
            if (artifact != null) {
                install(completion.manifest(), artifact);
            } else if (completion.cacheRead() && busy(failure)) {
                assetState = AssetState.WAITING_CACHE_CAPACITY;
                retryAt = ticks + CAPACITY_RETRY_TICKS;
            } else if (failure == null && completion.cacheRead()) {
                request();
            } else if (failure != null) {
                unavailable(classify(failure), failure);
            }
        }
    }

    private static void fragment(NavigationGraphFragmentPayload payload) {
        if (!sameManifest(payload.matchId(), payload.contextSequence(), payload.hash())) return;
        if (manifest.paged()) {
            if (pageTransfers != null) pageTransfers.fragment(payload, ticks);
            return;
        }
        if (payload.page() != -1 || payload.address().preloadPage() >= 0 || transfer == null) return;
        var owner = net.methanium.veiled.client.session.SpatialWorkOwner.capture(Minecraft.getInstance());
        if (owner == null) return;
        try {
            retryAt = ticks + TRANSFER_TIMEOUT_TICKS;
            if (!transfer.accept(payload.index(), payload.bytes())) return;
            var completed = transfer;
            transfer = null;
            assetState = AssetState.DECODING;
            var current = manifest;
            submit(current, owner, cancellation -> cache.store(current.hash(), completed.finish(), cancellation), completed);
        } catch (IllegalArgumentException failure) {
            unavailable(Failure.INVALID_ARTIFACT, failure);
        }
    }

    private static boolean sameManifest(java.util.UUID match, long sequence, String hash) {
        return manifest != null && current(manifest) && manifest.contextSequence() == sequence
            && manifest.matchId().equals(match) && manifest.hash().equals(hash);
    }

    private static void install(NavigationManifestPayload current, LoadedNavigationArtifact graph) {
        if (!current(current) || graph.graph().revision() != current.revision()) {
            if (decoded == graph) decoded = null;
            graph.close();
            if (current(current)) unavailable(Failure.INVALID_ARTIFACT,
                new InvalidNavigationArtifactException("Navigation manifest and graph revisions differ"));
            return;
        }

        var level = Minecraft.getInstance().level;
        if (level == null || !level.dimension().identifier().toString().equals(current.dimension())) {
            decoded = graph;
            assetState = AssetState.DECODING;
            return;
        }
        decoded = null;
        assetState = AssetState.READY;
        int portals = graph.graph().portals().size();
        ClientNavigationService.install(current.matchId(), current.contextSequence(), current.dimension(), graph);
        applyAccess(portals);
    }

    private static void applyAccess(int portalCount) {
        if (pendingAccess == null || manifest == null || !pendingAccess.graphHash().equals(manifest.hash())) return;
        if (pendingAccess.blockedPortals().stream().anyMatch(id -> id >= portalCount)) {
            net.methanium.veiled.Veiled.LOGGER.error("Navigation access references a portal outside its graph");
            ClientNavigationService.access(new NavigationAccessSnapshot(pendingAccess.revision(), false, java.util.Set.of()));
            return;
        }
        ClientNavigationService.access(new NavigationAccessSnapshot(pendingAccess.revision(), pendingAccess.permitted(), pendingAccess.blockedPortals()));
    }

    private static void receivePagedAccess(NavigationAccessPayload payload) {
        if (manifest != null && !manifest.paged() || pagedAccess != null && pagedAccess.revision() > payload.revision()) return;
        if (pagedAccess == null || pagedAccess.revision() < payload.revision()) pagedAccess = new ClientNavigationAccessParts(payload);
        try {
            pagedAccess.accept(payload);
        } catch (IllegalArgumentException failure) {
            ClientDiagnostics.error(DiagnosticFailurePoint.NAVIGATION_ARTIFACT, failure);
        }
        applyPagedAccess();
    }

    private static void applyPagedAccess() {
        if (manifest == null || assetState != AssetState.READY || pagedAccess == null || !pagedAccess.matches(manifest)) return;
        if (pagedAccess.snapshot() == null) ClientNavigationService.suspendPagedAccess();
        else ClientNavigationService.access(pagedAccess.snapshot());
    }
    private static boolean attached(java.util.UUID id, long sequence) {
        return !stopping && net.methanium.veiled.client.session.ClientSpatialState.matches(new net.methanium.veiled.spatial.SpatialContextId(id), sequence);
    }
    private static boolean current(NavigationManifestPayload value) {
        return attached(value.matchId(), value.contextSequence())
            && connectionEpoch == net.methanium.veiled.client.session.ClientSpatialState.connectionEpoch();
    }
    static java.util.concurrent.CompletableFuture<Void> shutdown(java.util.concurrent.CompletableFuture<Void> planners) {
        if (shutdown != null) return shutdown.copy();
        stopping = true;
        settings.stop();
        completions.stop();
        if (activeDecode != null) activeDecode.cancel();
        activeDecode = null;
        if (transfer != null) transfer.close();
        if (decoded != null) decoded.close();
        var pages = pageTransfers;
        pageTransfers = null;
        manifest = null;
        transfer = null;
        decoded = null;
        assetState = AssetState.ABSENT;
        assetFailure = null;
        pendingAccess = null;
        pagedAccess = null;
        var decoding = planners.handle((ignored, failure) -> null).thenCompose(ignored -> worker.drain());
        var priorPages = java.util.concurrent.CompletableFuture.allOf(retiredPages.stream().map(PageRetirement::settled)
            .toArray(java.util.concurrent.CompletableFuture[]::new));
        var pagesSettled = pages == null ? java.util.concurrent.CompletableFuture.<Void>completedFuture(null) : pages.retire();
        shutdown = java.util.concurrent.CompletableFuture.allOf(planners, decoding, priorPages, pagesSettled)
            .thenCompose(ignored -> cache.retire());
        return shutdown.copy();
    }

    public static void clear() {
        completions.invalidate();
        var oldDecode = activeDecode;
        activeDecode = null;
        if (oldDecode != null) oldDecode.cancel();
        if (transfer != null) transfer.close();
        if (decoded != null) decoded.close();
        manifest = null; transfer = null; decoded = null; pendingAccess = null;
        assetState = AssetState.ABSENT;
        assetFailure = null;
        retryAt = ticks;
        retries = 0;
        pagedAccess = null;
        ClientNavigationService.clear();
        if (pageTransfers != null) {
            var pages = pageTransfers;
            pageTransfers = null;
            var retirement = new PageRetirement(pages, pages.retire());
            retiredPages.add(retirement);
            retirement.settled().whenComplete((ignored, failure) -> {
                if (failure == null) retiredPages.remove(retirement);
            });
        }
    }
}
