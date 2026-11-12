package net.methanium.veiled.server;

import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.network.payload.setup.SelectHostedMapPayload;
import net.methanium.veiled.network.payload.setup.HostedMapProgressPayload;
import net.methanium.veiled.config.*;
import net.methanium.veiled.hosting.HostCompatibility;
import net.methanium.veiled.hosting.catalogue.*;
import net.methanium.veiled.map.packageio.InstalledPackageRegistry;
import net.methanium.veiled.server.hosting.HostedRoomStateStore;
import net.methanium.veiled.server.hosting.HostedServerContext;
import net.methanium.veiled.world.WorldIoExecutor;

/** Server-thread selection ownership, with serialized off-thread validation and snapshot writes. */
final class HostedMapService implements AutoCloseable {
    private final GameManager manager;
    private final HostedRoomStateStore store;
    private final InstalledPackageRegistry packages;
    private final HostedServerContext context;
    private final WorldIoExecutor storage = new WorldIoExecutor("Veiled-Room-Storage", 16);
    private InstalledPackageRegistry.Lease source;
    private HostedRoomStateStore.Snapshot snapshot;
    private HostedRoomStateStore.Snapshot uncertain;
    private InstalledPackageRegistry.Lease uncertainSource;
    private boolean busy;
    private static final class PendingPersist {
        final HostedRoomStateStore.Snapshot next;
        final InstalledPackageRegistry.Lease candidate;
        final CompletableFuture<Void> completion = new CompletableFuture<>();
        CompletableFuture<HostedRoomStateStore.WriteResult> io;
        long retryAt;
        Throwable failure;
        PendingPersist(HostedRoomStateStore.Snapshot next, InstalledPackageRegistry.Lease candidate,
                CompletableFuture<HostedRoomStateStore.WriteResult> io) {
            this.next = next; this.candidate = candidate; this.io = io;
        }
    }
    private PendingPersist pendingPersist;
    private CompletableFuture<HostedRoomStateStore.Snapshot> verification;
    private CompletableFuture<Void> verificationCompletion;
    private Job candidate;
    private Job displayed;
    private final java.nio.file.Path packageRoot;
    private final java.util.concurrent.ThreadPoolExecutor content = new java.util.concurrent.ThreadPoolExecutor(1,1,0,
        java.util.concurrent.TimeUnit.MILLISECONDS,new java.util.concurrent.ArrayBlockingQueue<>(2),task -> {
            var thread=new Thread(task,"Veiled-Room-Content");thread.setDaemon(true);return thread;
        },new java.util.concurrent.ThreadPoolExecutor.AbortPolicy());
    private static final class Job {
        net.minecraft.server.level.ServerPlayer actor;
        final SelectHostedMapPayload command;
        volatile PackageWorkPhase phase=PackageWorkPhase.QUEUED;
        volatile boolean cancelled;
        volatile boolean promoting;
        volatile long received,expected=-1;
        volatile String name="",error="";
        volatile AutoCloseable transport;
        volatile InstalledPackageRegistry.Lease prepared;
        java.util.concurrent.Future<?> task;
        Job(net.minecraft.server.level.ServerPlayer actor,SelectHostedMapPayload command){this.actor=actor;this.command=command;}
        synchronized void phase(PackageWorkPhase phase){
            if(cancelled)throw new java.util.concurrent.CancellationException();
            if(phase==PackageWorkPhase.PROMOTING_CACHE)promoting=true;
            this.phase=phase;
        }
        synchronized void cancel() {
            cancelled=true;
            if(!promoting && task!=null)task.cancel(true);
            var active=transport;if(active!=null)try{active.close();}catch(Exception closing){net.methanium.veiled.Veiled.LOGGER.debug("Cancelled package transport close failed",closing);}
        }
    }
    private record Operation(UUID actor, UUID id) {}
    private record Outcome(net.methanium.veiled.network.payload.setup.SelectHostedMapPayload command,
            net.methanium.veiled.network.payload.setup.SetupApplyResultPayload result) {}
    private final java.util.Map<Operation, Outcome> outcomes = new java.util.LinkedHashMap<>();
    private static final int MAX_OUTCOMES = 256;
    private boolean closing;
    private final java.util.Set<Job> jobs = new java.util.HashSet<>();
    private long progressRevision;
    private HostedMapProgressPayload lastProgress;
    private record ProgressDelivery(net.minecraft.server.level.ServerPlayer connection,long revision){}
    private final java.util.Map<UUID,ProgressDelivery> progressDeliveries=new java.util.HashMap<>();

    HostedMapService(GameManager manager, HostedServerContext context, WaitingConfig legacy) {
        this.manager = manager;
        this.context = context;
        packages = new InstalledPackageRegistry(context.storage().installedPackages());
        packageRoot=context.storage().installedPackages();
        store = new HostedRoomStateStore(context.storage().profileRoot().resolve("room.json"));
        var initial = context.source();
        var restore = storage.supply(() -> net.methanium.veiled.server.hosting.HostedBootstrapResolver.resolve(context, legacy));
        manager.server.managedBlock(restore::isDone);
        try {
            snapshot = restore.join();
            if(!initial.selection().equals(snapshot.selection()) || !initial.release().releaseId().equals(snapshot.releaseId()))
                throw new java.util.concurrent.CompletionException(new net.methanium.veiled.server.hosting.HostedBootstrapResolver.IntentMismatchException());
            source = initial.retain();
            // Bootstrap ownership ends here. Match and room sources now retain their own pins.
            initial.close();
            publishCommittedSelection();
        } catch (RuntimeException failure) {
            storage.close(); throw failure;
        }
    }

    InstalledPackageRegistry.Lease source() { return source; }
    HostedRoomStateStore.Snapshot snapshot() { return snapshot; }
    boolean blocked() { return busy || uncertain != null; }
    boolean startBlocked() { return blocked() || candidate != null; }

    void select(net.minecraft.server.level.ServerPlayer actor, net.methanium.veiled.network.payload.setup.SelectHostedMapPayload command) {
        if (!manager.roomEpoch().equals(command.roomEpoch()) || !SetupAuthority.mayEdit(manager.server, actor, true)) {
            sendUntracked(actor, command, "error.veiled.setup.unavailable"); return;
        }
        var previous = outcomes.get(new Operation(actor.getUUID(), command.operationId()));
        if (previous != null) {
            if (previous.command().equals(command)) sendResult(actor, previous.result());
            else sendUntracked(actor, command, "error.veiled.setup.operation_reused");
            return;
        }
        if (candidate != null && candidate.command.operationId().equals(command.operationId())) {
            if (!candidate.actor.getUUID().equals(actor.getUUID()) || !candidate.command.equals(command))
                sendUntracked(actor, command, "error.veiled.setup.operation_reused");
            else candidate.actor = actor;
            return;
        }
        if (outcomes.size() >= MAX_OUTCOMES) {
            sendUntracked(actor, command, "error.veiled.setup.operation_history_exhausted"); return;
        }
        if (closing || blocked() || !manager.isWaitingOperational()) {
            reply(actor, command, "error.veiled.setup.saving"); return;
        }
        if (!expected(command)) { reply(actor, command, "error.veiled.setup.conflict"); return; }
        if(candidate!=null)cancelJob(candidate,"error.veiled.setup.selection_superseded");
        var job=new Job(actor,command);candidate=displayed=job;jobs.add(job);
        try { job.task=content.submit(() -> {
            Throwable failure=null;
            try {
                job.phase(PackageWorkPhase.AUTHENTICATING);
                var release=packages.installed().stream().filter(value -> value.selection().equals(command.selection()) && value.releaseId().equals(command.releaseId())).findFirst().orElse(null);
                boolean repair=false;
                if(release!=null) {
                    try {job.prepared=packages.acquire(command.selection(),HostCompatibility.current(release.compatibility().requiredStemIds()));}
                    catch(IOException damaged){repair=true;}
                }
                if(release==null || repair){
                    var origin=net.methanium.veiled.hosting.HostingConfiguration.load().catalogueBaseUri();
                    if(origin==null)throw new CatalogueException(CatalogueException.Reason.UNAVAILABLE,"Catalogue is unavailable");
                    try(var catalogue=new net.methanium.veiled.hosting.catalogue.PublishedCatalogue(origin)){
                        job.transport=catalogue;if(job.cancelled)throw new java.util.concurrent.CancellationException();
                        release=catalogue.list().stream().filter(value -> value.releaseId().equals(command.releaseId()) && value.selection().equals(command.selection())).findFirst()
                            .orElseThrow(() -> new CatalogueException(CatalogueException.Reason.DESCRIPTOR_MISMATCH,"Release identity is not in the configured catalogue"));
                        release=catalogue.authenticate(release);
                    }finally{job.transport=null;}
                    job.name=release.displayName();job.expected=release.archiveBytes();
                    try(var installer=new net.methanium.veiled.map.packageio.MapPackageInstaller(origin,packageRoot,packages)){
                        job.transport=installer;if(job.cancelled)throw new java.util.concurrent.CancellationException();
                        var expected=HostCompatibility.current(release.compatibility().requiredStemIds());
                        if(repair) {
                            try(var prepared=installer.prepare(release,expected,() -> job.cancelled,received -> job.received=received,job::phase)) {
                                job.phase(PackageWorkPhase.PROMOTING_CACHE);
                                packages.repairValidated(prepared,release,expected);
                            }
                        } else installer.install(release,expected,() -> job.cancelled,received -> job.received=received,job::phase);
                    }finally{job.transport=null;}
                }
                if(job.cancelled)throw new java.util.concurrent.CancellationException();
                job.name=release.displayName();job.phase(PackageWorkPhase.VALIDATING_CONTENT);
                if(job.prepared==null)job.prepared=packages.acquire(command.selection(),HostCompatibility.current(release.compatibility().requiredStemIds()));
                if(!job.prepared.release().releaseId().equals(command.releaseId()))throw new IOException("Selection receipt identity mismatch");
                job.phase(PackageWorkPhase.READY_TO_COMMIT);
            }catch(Throwable rejected){failure=rejected;}finally{job.promoting=false;}
            var result=failure;manager.server.execute(() -> finish(job,result));
        });}catch(java.util.concurrent.RejectedExecutionException full){jobs.remove(job);candidate=null;job.phase=PackageWorkPhase.FAILED;job.error="error.veiled.setup.saving";reply(actor,command,job.error);}
    }

    private void finish(Job job,Throwable failure) {
        jobs.remove(job);var prepared=job.prepared;var command=job.command;var actor=job.actor;
        if(job.cancelled || candidate!=job || closing){if(prepared!=null)prepared.close();return;}
        if(failure!=null){
            if(prepared!=null)prepared.close();candidate=null;
            job.error=preparationError(failure,job.phase);
            job.phase=failure instanceof java.util.concurrent.CancellationException?PackageWorkPhase.CANCELLED:PackageWorkPhase.FAILED;
            net.methanium.veiled.Veiled.LOGGER.warn("Hosted package preparation failed",failure);
            reply(actor,command,job.error);return;
        }
        if(!expected(command) || !SetupAuthority.mayEdit(manager.server,actor,manager.isWaitingOperational()) || blocked()){
            prepared.close();candidate=null;job.phase=PackageWorkPhase.FAILED;job.error="error.veiled.setup.conflict";reply(actor,command,job.error);return;
        }
        try {
                for (var stem : prepared.release().compatibility().requiredStemIds()) {
                    if (!manager.server.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.LEVEL_STEM)
                            .containsKey(net.minecraft.resources.Identifier.parse(stem))) throw new IOException("Required dimension stem is missing");
                }
                var config = new WaitingConfig(prepared.selection().mapId(), manager.waitingConfig().roster(),
                    command.clearOverrides() ? GameConfigOverrides.none() : manager.waitingConfig().gameOverrides());
                manager.configuration.resolveGameConfig(prepared.definition(), config.gameOverrides());
                String digest = PackageHashes.sha256(StrictJson.GSON.toJson(command).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                var next = new HostedRoomStateStore.Snapshot(1, UUID.randomUUID(), command.releaseId(), command.selection(), config,
                    snapshot.configRevision() + 1, snapshot.selectionRevision() + (command.selection().equals(snapshot.selection()) ? 0 : 1),
                    command.operationId(), digest);
                job.phase=PackageWorkPhase.COMMITTING;
                publishProgress();
                persist(next, prepared).whenComplete((ignored, storageFailure) -> {
                    candidate = null;
                    job.phase=storageFailure==null?PackageWorkPhase.COMPLETED:PackageWorkPhase.FAILED;
                    job.error=storageFailure==null?"":"error.veiled.setup.storage_failed";
                    reply(job.actor, command, job.error);
                });
            } catch (IOException | RuntimeException rejected) {
                // Persist owns a candidate once its write begins, including an uncertain write.
                if (source != prepared && uncertainSource != prepared) prepared.close();
                candidate = null;job.phase=PackageWorkPhase.FAILED;job.error=uncertain != null ? "error.veiled.setup.storage_uncertain" : "error.veiled.setup.selection_failed";reply(actor,command,job.error);
                net.methanium.veiled.Veiled.LOGGER.warn("Hosted selection failed", rejected);
            }
    }
    private static String preparationError(Throwable failure,PackageWorkPhase phase) {
        if(failure instanceof net.methanium.veiled.map.packageio.PackageInUseException)return "error.veiled.package.in_use";
        if(failure instanceof StorageBudget.InsufficientStorageException)return "error.veiled.package.insufficient_storage";
        if(failure instanceof net.methanium.veiled.map.packageio.MapPackageInstaller.IncompatibleReleaseException)return "hosting.veiled.incompatible";
        if(failure instanceof java.util.concurrent.CancellationException)return "error.veiled.setup.selection_cancelled";
        if(failure instanceof CatalogueException catalogue)return catalogue.reason()==CatalogueException.Reason.UNAVAILABLE
            ?"error.veiled.package.catalogue_unavailable":"error.veiled.package.descriptor_mismatch";
        return switch(phase) {
            case VERIFYING_ARCHIVE,EXTRACTING,VALIDATING_CONTENT -> "error.veiled.package.validation_failed";
            case PROMOTING_CACHE -> "error.veiled.package.damaged_cache";
            default -> "hosting.veiled.install_failed";
        };
    }

    void cancel(net.minecraft.server.level.ServerPlayer actor,HostedMapProgressPayload.Cancel request){
        if(!request.epoch().equals(manager.roomEpoch()) || !SetupAuthority.mayEdit(manager.server,actor,true))return;
        if(candidate!=null && candidate.command.operationId().equals(request.operation()) && !busy)cancelJob(candidate,"error.veiled.setup.selection_cancelled");
        publishProgress();
    }
    private void cancelJob(Job job,String error){job.cancel();job.phase=PackageWorkPhase.CANCELLED;job.error=error;if(candidate==job)candidate=null;reply(job.actor,job.command,error);}
    void publishProgress(){
        publishCommittedSelection();
        var job=displayed;
        var next=new HostedMapProgressPayload(manager.roomEpoch(),0,job==null?null:job.command.operationId(),job==null?"":job.command.releaseId(),job==null?"":job.name,
            job==null?PackageWorkPhase.IDLE:job.phase,job==null?0:job.received,job==null?-1:job.expected,job!=null && candidate==job && !busy && job.phase!=PackageWorkPhase.COMMITTING,job==null?"":job.error);
        if(!next.equals(lastProgress)){lastProgress=next;progressRevision++;}
        for(var player:manager.server.getPlayerList().getPlayers()){
            var sent=progressDeliveries.get(player.getUUID());if(sent!=null && sent.connection()==player && sent.revision()==progressRevision)continue;
            try{manager.packetSender.send(player,new HostedMapProgressPayload(next.epoch(),progressRevision,next.operation(),next.releaseId(),next.displayName(),next.phase(),next.received(),next.expected(),next.cancellable(),next.error()));progressDeliveries.put(player.getUUID(),new ProgressDelivery(player,progressRevision));}
            catch(RuntimeException delivery){net.methanium.veiled.Veiled.LOGGER.debug("Map progress delivery will retry",delivery);}
        }
        progressDeliveries.keySet().removeIf(id -> manager.server.getPlayerList().getPlayer(id)==null);
    }

    private boolean expected(net.methanium.veiled.network.payload.setup.SelectHostedMapPayload command) {
        return command.expectedConfigRevision() == snapshot.configRevision() && command.expectedSelectionRevision() == snapshot.selectionRevision();
    }

    private InstalledPackageRegistry.Lease acquire(InstalledMapSelection selection) throws IOException {
        var release = packages.installed().stream().filter(value -> value.selection().equals(selection)).findFirst()
            .orElseThrow(() -> new IOException("Installed release receipt is missing"));
        return packages.acquire(selection, HostCompatibility.current(release.compatibility().requiredStemIds()));
    }

    private void reply(net.minecraft.server.level.ServerPlayer actor,
            net.methanium.veiled.network.payload.setup.SelectHostedMapPayload command, String error) {
        respond(actor, command, error, true);
    }

    private void sendUntracked(net.minecraft.server.level.ServerPlayer actor, SelectHostedMapPayload command, String error) {
        respond(actor, command, error, false);
    }

    private void respond(net.minecraft.server.level.ServerPlayer actor, SelectHostedMapPayload command, String error, boolean record) {
        var status = error.isEmpty() ? net.methanium.veiled.network.payload.setup.SetupApplyResultPayload.Status.APPLIED
            : error.equals("error.veiled.setup.conflict") ? net.methanium.veiled.network.payload.setup.SetupApplyResultPayload.Status.CONFLICT
            : net.methanium.veiled.network.payload.setup.SetupApplyResultPayload.Status.INVALID;
        var result = new net.methanium.veiled.network.payload.setup.SetupApplyResultPayload(manager.roomEpoch(), command.operationId(), status,
            snapshot.configRevision(), error);
        // Do not replace a successful recorded result on inconsistent operation-ID reuse.
        var operation = new Operation(actor.getUUID(), command.operationId());
        if (record && !error.equals("error.veiled.setup.operation_reused") && !error.equals("error.veiled.setup.storage_uncertain")
                && !error.equals("error.veiled.setup.saving") && !outcomes.containsKey(operation) && outcomes.size() < MAX_OUTCOMES)
            outcomes.put(operation, new Outcome(command, result));
        sendResult(actor, result);
    }

    private void sendResult(net.minecraft.server.level.ServerPlayer actor,
            net.methanium.veiled.network.payload.setup.SetupApplyResultPayload result) {
        if (manager.server.getPlayerList().getPlayer(actor.getUUID()) == actor) {
            try { manager.packetSender.send(actor, new net.methanium.veiled.network.payload.setup.SelectHostedMapPayload.Result(result)); }
            catch (RuntimeException delivery) { net.methanium.veiled.Veiled.LOGGER.warn("Map selection result delivery failed; retry the same operation", delivery); }
        }
    }

    CompletableFuture<Void> commit(WaitingConfig config, UUID operation, String digest) {
        if (blocked()) throw VeiledOperationException.translated("error.veiled.setup.saving");
        var next = new HostedRoomStateStore.Snapshot(1, UUID.randomUUID(), snapshot.releaseId(), snapshot.selection(), config,
            snapshot.configRevision() + 1, snapshot.selectionRevision(), operation, digest);
        return persist(next, null);
    }

    CompletableFuture<Void> verifySnapshot() {
        if (blocked()) throw VeiledOperationException.translated("error.veiled.setup.saving");
        busy = true;
        verification = storage.supply(store::load);
        verificationCompletion = new CompletableFuture<>();
        return verificationCompletion;
    }

    private CompletableFuture<Void> persist(HostedRoomStateStore.Snapshot next, InstalledPackageRegistry.Lease candidate) {
        busy = true;
        var target = store;
        var write = storage.submit(() -> {
            var result = target.write(next);
            return result instanceof HostedRoomStateStore.WriteResult.Uncertain ? target.reconcile(next) : result;
        });
        if (!write.admitted()) {
            busy = false;
            if (candidate != null) candidate.close();
            return CompletableFuture.failedFuture(VeiledOperationException.translated("error.veiled.setup.saving"));
        }
        pendingPersist = new PendingPersist(next, candidate, write.completion());
        return pendingPersist.completion;
    }

    void tickPersistence() {
        if (verification != null && verification.isDone()) {
            var read = verification; var completion = verificationCompletion;
            verification = null; verificationCompletion = null;
            try {
                if (!read.join().equals(snapshot)) throw new IllegalStateException("Room snapshot changed outside its authoritative writer");
                busy = false; completion.complete(null);
            } catch (RuntimeException failure) {
                uncertain = snapshot;
                pendingPersist = new PendingPersist(snapshot, null, null);
                pendingPersist.failure = failure;
                completion.completeExceptionally(failure);
            }
        }
        var pending = pendingPersist;
        if (pending == null) return;
        if (pending.io == null) {
            if (closing || System.nanoTime() < pending.retryAt) return;
            var target = store;
            var next = pending.next;
            var retry = storage.submit(() -> target.reconcile(next));
            if (!retry.admitted()) { pending.retryAt = System.nanoTime() + 1_000_000_000L; return; }
            pending.io = retry.completion();
        }
        if (!pending.io.isDone()) return;
        HostedRoomStateStore.WriteResult result;
        try { result = pending.io.join(); }
        catch (RuntimeException failure) { retainUncertain(pending, failure); return; }
        pending.io = null;
        if (result instanceof HostedRoomStateStore.WriteResult.Committed committed
                && committed.commitId().equals(pending.next.commitId())) {
            var previous = source;
            snapshot = pending.next;
            if (pending.candidate != null) source = pending.candidate;
            uncertain = null; uncertainSource = null; pendingPersist = null; busy = false;
            manager.configuration.adoptHostedSnapshot(snapshot);
            // Complete the operation before fallible publication or old-lease cleanup.
            pending.completion.complete(null);
            try { publishCommittedSelection(); }
            catch (RuntimeException failure) { net.methanium.veiled.Veiled.LOGGER.error("Committed selection advertisement will retry", failure); }
            if (pending.candidate != null && previous != null) {
                try { previous.close(); }
                catch (RuntimeException failure) { net.methanium.veiled.Veiled.LOGGER.error("Previous selection lease release failed after commit", failure); }
            }
        } else if (result instanceof HostedRoomStateStore.WriteResult.NotCommitted failed && uncertain == null) {
            pendingPersist = null; busy = false;
            if (pending.candidate != null) pending.candidate.close();
            pending.completion.completeExceptionally(failed.cause());
        } else {
            retainUncertain(pending, result instanceof HostedRoomStateStore.WriteResult.Uncertain failed
                ? failed.cause() : new IllegalStateException("Commit identity mismatch"));
        }
    }

    private void retainUncertain(PendingPersist pending, Throwable failure) {
        uncertain = pending.next; uncertainSource = pending.candidate;
        pending.io = null; pending.failure = failure; pending.retryAt = System.nanoTime() + 1_000_000_000L;
        if (displayed != null && displayed.phase == PackageWorkPhase.COMMITTING) displayed.error = "error.veiled.setup.storage_uncertain";
        net.methanium.veiled.Veiled.LOGGER.warn("Room commit {} awaits reconciliation", pending.next.commitId(), failure);
    }

    private void publishCommittedSelection() {
        context.advertisement().set(source==null?null:new net.methanium.veiled.server.hosting.HostedMapAdvertisement(
            manager.roomEpoch(),snapshot.selectionRevision(),source.release().releaseId(),source.release().displayName(),source.selection()));
    }

    @Override public void close() {
        closing = true;
        for(var job:jobs)job.cancel();
        content.shutdown();
        var stopped=storage.supply(() -> {content.awaitTermination(Long.MAX_VALUE,java.util.concurrent.TimeUnit.NANOSECONDS);return null;});
        manager.server.managedBlock(stopped::isDone);stopped.join();
        var drained = storage.drain(); manager.server.managedBlock(drained::isDone); drained.join();
        tickPersistence();
        for(var job:jobs)if(job.prepared!=null && job.prepared!=source && job.prepared!=uncertainSource)job.prepared.close();
        jobs.clear();
        if (uncertain != null) {
            var result = store.reconcile(uncertain);
            if (result instanceof HostedRoomStateStore.WriteResult.Uncertain failed)
                net.methanium.veiled.Veiled.LOGGER.error("Room snapshot requires recovery on next startup", failed.cause());
        }
        if (uncertainSource != null) uncertainSource.close();
        if (source != null) source.close();
    }
}
