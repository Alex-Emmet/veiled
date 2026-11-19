package net.methanium.veiled.server.hosting.map;
import net.methanium.veiled.server.WaitingConfigurationCoordinator;

import net.methanium.veiled.config.model.GameConfigOverrides;
import net.methanium.veiled.config.model.WaitingConfig;

import net.methanium.veiled.hosting.catalogue.CatalogueException;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.hosting.catalogue.archive.PackageWorkPhase;
import net.methanium.veiled.hosting.catalogue.archive.StorageBudget;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.hosting.catalogue.release.InstalledMapSelection;

import net.methanium.veiled.server.runtime.*;
import net.methanium.veiled.server.presentation.MatchPacketSender;
import net.methanium.veiled.server.setup.*;

import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.network.payload.setup.map.SelectHostedMapPayload;
import net.methanium.veiled.network.payload.setup.map.HostedMapProgressPayload;
import net.methanium.veiled.hosting.HostCompatibility;
import net.methanium.veiled.hosting.catalogue.*;
import net.methanium.veiled.map.packageio.InstalledPackageRegistry;
import net.methanium.veiled.server.hosting.HostedRoomStateStore;
import net.methanium.veiled.server.hosting.HostedServerContext;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;

final class PackagePreparationService {
    private final net.minecraft.server.MinecraftServer server;
    private final InstalledPackageRegistry packages;
    private final java.nio.file.Path packageRoot;
    private final java.util.Set<Job> jobs = new java.util.HashSet<>();
    private final java.util.concurrent.ThreadPoolExecutor content = new java.util.concurrent.ThreadPoolExecutor(1, 1, 0,
        java.util.concurrent.TimeUnit.MILLISECONDS, new java.util.concurrent.ArrayBlockingQueue<>(2), task -> {
            var thread = new Thread(task, "Veiled-Room-Content"); thread.setDaemon(true); return thread;
        }, new java.util.concurrent.ThreadPoolExecutor.AbortPolicy());
    static final class Job {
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

    PackagePreparationService(net.minecraft.server.MinecraftServer server, InstalledPackageRegistry packages, java.nio.file.Path packageRoot) {
        this.server = server; this.packages = packages; this.packageRoot = packageRoot;
    }
    void submit(Job job, java.util.function.BiConsumer<Job, Throwable> completed) {
        var command = job.command;
        jobs.add(job);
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
            var result=failure;server.execute(() -> completed.accept(job,result));
        });}catch(java.util.concurrent.RejectedExecutionException full){ jobs.remove(job); throw full; }
    }
    void finished(Job job) { jobs.remove(job); }
    void cancel(Job job) {
        job.cancel();
        if (job.task instanceof Runnable queued && content.remove(queued)) jobs.remove(job);
    }
    void shutdown() {
        for (var job : java.util.List.copyOf(jobs)) cancel(job);
        content.shutdown();
    }
    void shutdownNow() { content.shutdownNow(); }
    void awaitTermination() throws InterruptedException { content.awaitTermination(Long.MAX_VALUE, java.util.concurrent.TimeUnit.NANOSECONDS); }
    void closePrepared(InstalledPackageRegistry.Lease source, InstalledPackageRegistry.Lease uncertainSource) {
        for (var job : jobs) if (job.prepared != null && job.prepared != source && job.prepared != uncertainSource) job.prepared.close();
        jobs.clear();
    }
}
