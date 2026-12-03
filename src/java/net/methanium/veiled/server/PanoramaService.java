package net.methanium.veiled.server;

import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.hosting.catalogue.panorama.PanoramaLimits;
import net.methanium.veiled.hosting.catalogue.panorama.PanoramaManifest;
import net.methanium.veiled.hosting.catalogue.panorama.PanoramaManifestCodec;
import net.methanium.veiled.hosting.catalogue.release.MapPanoramaRef;

import net.methanium.veiled.server.runtime.*;

import net.methanium.veiled.map.authoring.MapEditorService;
import net.methanium.veiled.map.persistence.PanoramaStore;

import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Future;
import net.methanium.veiled.hosting.catalogue.*;
import net.methanium.veiled.map.packageio.InstalledPackageRegistry;
import net.methanium.veiled.network.payload.setup.map.PanoramaProtocol.*;
import net.methanium.veiled.infrastructure.world.*;
import net.methanium.veiled.server.lifecycle.DetachedStorageDrain;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;

/** Optional presentation traffic never participates in admission or match preparation. */
public final class PanoramaService {
    private record Policy(int uploads, int transfers, int queuedRequests, int outcomes, int requestsPerTick, long idleTicks) {}
    private static final Policy POLICY = new Policy(2,4,16,128,4,2400);
    private final net.minecraft.server.MinecraftServer server;
    private final net.methanium.veiled.server.presentation.MatchPacketSender packets;
    private final net.methanium.veiled.server.hosting.map.HostedMapService hostedMaps;
    private final java.util.function.Supplier<UUID> roomEpoch;
    private final net.methanium.veiled.server.runtime.AssetSendScheduler assets;
    private final MapEditorService editor;
    private final PanoramaStore store;
    private final PanoramaStorageRelease storage;
    private final WorldIoExecutor io = new WorldIoExecutor("Veiled-Panorama-IO",16);
    private final CompletableFuture<Void> ready;
    private CompletableFuture<Void> shutdown;
    private final Map<UUID, Grant> grants = new HashMap<>();
    private record Key(UUID actor, UUID operation) {}
    private record Outcome(Command command, Status result) {}
    private final Map<Key, Outcome> outcomes = new HashMap<>();
    private final Map<UUID, Transfer> transfers = new HashMap<>();
    private final Set<Transfer> retiring = new HashSet<>();
    private final Set<CompletableFuture<Void>> packageReleases = new HashSet<>();
    private record Advertisement(ServerPlayer connection,Info info){}
    private final Map<UUID, Advertisement> advertised = new HashMap<>();
    private final Map<UUID, Long> advertisementRetry = new HashMap<>();
    private volatile boolean closed;
    private long requestTick=-1;
    private final Map<UUID,Integer> requestCounts=new HashMap<>();
    private record PendingRequest(ServerPlayer actor,Request request){}
    private final Map<UUID,PendingRequest> queuedRequests=new LinkedHashMap<>();
    private final Map<UUID,PendingRequest> deferredCredits=new HashMap<>();

    private static final class Grant {
        final UUID id;
        final ServerPlayer actor;
        final Command command;
        final MapEditorService.PanoramaContext context;
        final PanoramaStorageRelease.Upload staging;
        PanoramaManifest manifest;
        int file = -1, offset;
        boolean busy, cancelled, finishing;
        long touched;
        Grant(UUID id, ServerPlayer actor, Command command, MapEditorService.PanoramaContext context,
                PanoramaStorageRelease.Upload staging, long tick) {
            this.id = id;
            this.actor = actor;
            this.command = command;
            this.context = context;
            this.staging = staging;
            touched = tick;
        }
    }
    private static final class Transfer {
        final ServerPlayer actor;
        final Request first;
        final ServerGamePacketListenerImpl connection;
        final Path root;
        final InstalledPackageRegistry.Lease lease;
        int file=-1,offset;
        WorldIoExecutor.CancellableSubmission<Chunk> read;
        boolean cancelled;
        long touched;
        Chunk last;
        Chunk pending;
        boolean advancePending;
        Transfer(ServerPlayer actor, Request first, Path root, InstalledPackageRegistry.Lease lease, long tick) {
            this.actor = actor;
            this.connection = actor.connection;
            this.first = first;
            this.root = root;
            this.lease = lease;
            touched = tick;
        }
    }

    PanoramaService(net.minecraft.server.MinecraftServer server, net.methanium.veiled.server.presentation.MatchPacketSender packets,
            net.methanium.veiled.server.hosting.map.HostedMapService hostedMaps, java.util.function.Supplier<UUID> roomEpoch,
            net.methanium.veiled.server.runtime.AssetSendScheduler assets, MapEditorService editor, PanoramaStore store, Path spool) {
        this.server=server;this.packets=packets;this.hostedMaps=hostedMaps;this.roomEpoch=roomEpoch;this.assets=assets;
        this.editor = editor;
        this.store = store;
        storage = new PanoramaStorageRelease(spool);
        ready = io.run(storage::acquire);
        ready.whenComplete((ignored,failure) -> {if(failure!=null)net.methanium.veiled.Veiled.LOGGER.warn("Panorama upload storage is unavailable",failure);});
    }
    private boolean online(ServerPlayer actor) { return !closed && server.getPlayerList().getPlayer(actor.getUUID())==actor; }
    private boolean administrator(ServerPlayer actor) { return online(actor) && VeiledPermissions.canAdminister(actor.createCommandSourceStack()); }
    private boolean send(ServerPlayer actor,net.minecraft.network.protocol.common.custom.CustomPacketPayload packet) {
        if (!online(actor)) return false;
        try { packets.send(actor,packet); return true; }
        catch (RuntimeException failure) { net.methanium.veiled.Veiled.LOGGER.debug("Optional panorama delivery failed",failure); return false; }
    }
    public void command(ServerPlayer actor,Command command) {
        retireOutcomes();
        var key=new Key(actor.getUUID(),command.operation());
        var previous=outcomes.get(key);
        if (!administrator(actor)) return;
        if (previous!=null) {
            if (previous.command().equals(command)) send(actor,previous.result());
            else send(actor,new Status(command.operation(),command.operation(),Phase.FAILED,-1,0,null,"error.veiled.setup.operation_reused"));
            return;
        }
        var current=grants.values().stream().filter(g -> g.actor==actor && g.command.operation().equals(command.operation())).findFirst().orElse(null);
        if (current!=null) { if(current.command.equals(command)) credit(current);else send(actor,new Status(command.operation(),current.id,Phase.FAILED,-1,0,null,"error.veiled.setup.operation_reused"));return; }
        UUID id=command.operation();
        try {
            if(ready.isCompletedExceptionally())throw new IOException("Panorama upload storage is unavailable");
            if(outcomes.size()+grants.size()>=POLICY.outcomes()) throw new IOException("Capture result budget exhausted");
            var context=editor.panoramaContext(actor,command.session(),command.revision());
            if(command.action()!=Action.BEGIN) {
                editor.editPanorama(actor,command.session(),command.revision(),command.action()==Action.REMOVE,command.yaw());
                var result=new Status(command.operation(),id,Phase.ATTACHED,0,0,editor.panorama(actor.getUUID()),"");
                outcomes.put(key,new Outcome(command,result));send(actor,result);return;
            }
            if(grants.size()>=POLICY.uploads() || grants.values().stream().anyMatch(g -> g.actor==actor)) throw new IOException("Capture is busy");
            var upload = UUID.randomUUID();
            var grant = new Grant(upload, actor, command, context, storage.upload(upload), server.getTickCount());
            grants.put(grant.id,grant);
            send(actor,new Status(command.operation(),grant.id,Phase.GRANTED,-1,0,null,""));
        } catch(Exception failure) { send(actor,new Status(command.operation(),id,Phase.FAILED,-1,0,null,"error.veiled.map.panorama.unavailable")); }
    }
    private void retireOutcomes() {
        outcomes.entrySet().removeIf(entry -> {
            var command=entry.getValue().command();
            // Editor sessions and draft revisions never become current again after invalidation.
            return !editor.ownsPanoramaRevision(entry.getKey().actor(),command.session(),command.revision());
        });
    }
    private boolean current(Grant grant) {
        if(!administrator(grant.actor) || grant.cancelled) return false;
        try { return grant.context.equals(editor.panoramaContext(grant.actor,grant.command.session(),grant.command.revision())); }
        catch(RuntimeException stale) { return false; }
    }
    public void upload(ServerPlayer actor,Upload packet) {
        var grant=grants.get(packet.upload());
        if(grant==null || grant.actor!=actor || grant.busy || grant.finishing) return;
        if(!current(grant)) { end(grant,Phase.FAILED,"error.veiled.map.panorama.stale",null);return; }
        if(packet.file()!=grant.file || packet.offset()!=grant.offset) { credit(grant);return; }
        grant.busy=true; grant.touched=server.getTickCount();
        byte[] bytes = packet.bytes();
        var staging = grant.staging;
        var currentManifest = grant.manifest;
        io.supply(() -> {
            ready.join();
            staging.open();
            if(packet.file()==-1) {
                var manifest=PanoramaManifestCodec.decode(bytes);
                if(!Arrays.equals(bytes,PanoramaManifestCodec.encode(manifest))) throw new IOException("Noncanonical media manifest");
                long total=bytes.length;for(var face:manifest.faces())total+=face.bytes();
                if(total>PanoramaLimits.MAX_ASSET_BYTES)throw new IOException("Media byte limit");
                Files.write(staging.directory().resolve("manifest.json"),bytes,StandardOpenOption.CREATE_NEW);return manifest;
            }
            var face = currentManifest.faces().get(packet.file());
            if(packet.offset()+bytes.length>face.bytes())throw new IOException("Face byte limit");
            try(var file=FileChannel.open(staging.directory().resolve(face.path()),StandardOpenOption.CREATE,StandardOpenOption.WRITE)) {
                file.position(packet.offset());var data=ByteBuffer.wrap(bytes);while(data.hasRemaining())file.write(data);
            }
            return currentManifest;
        }).whenComplete((manifest, failure) -> onLiveServer(() -> {
            if (!finishUploadIo(grant, failure)) return;
            grant.manifest=manifest;
            if(grant.file==-1) { grant.file=0;grant.offset=0; }
            else { grant.offset+=bytes.length;if(grant.offset==manifest.faces().get(grant.file).bytes()){grant.file++;grant.offset=0;} }
            credit(grant);
        }));
    }
    private void credit(Grant g) { send(g.actor,new Status(g.command.operation(),g.id,g.finishing?Phase.VALIDATING:g.file==-1?Phase.GRANTED:Phase.CREDIT,g.file,g.offset,null,"")); }
    public void finish(ServerPlayer actor,Finish packet) {
        var grant=grants.get(packet.upload());
        if(grant==null) {
            outcomes.entrySet().stream().filter(e -> e.getKey().actor().equals(actor.getUUID()) && e.getValue().result().upload().equals(packet.upload()))
                .findFirst().ifPresent(e -> send(actor,e.getValue().result()));return;
        }
        if(grant.actor!=actor)return;
        if(packet.cancel()) { end(grant,Phase.CANCELLED,"",null);return; }
        if(grant.busy || grant.finishing || grant.file!=6) { credit(grant);return; }
        if(!current(grant)) { end(grant,Phase.FAILED,"error.veiled.map.panorama.stale",null);return; }
        grant.busy=true;grant.finishing=true;credit(grant);
        var directory = grant.staging.directory();
        io.supply(() -> store.commit(directory)).whenComplete((media, failure) -> onLiveServer(() -> {
            if (!finishUploadIo(grant, failure)) return;
            try {
                if(!current(grant))throw new IllegalStateException("Stale capture");
                editor.attachPanorama(actor,grant.context,media,grant.command.yaw());
                end(grant,Phase.ATTACHED,"",editor.panorama(actor.getUUID()));
            }catch(RuntimeException stale){end(grant,Phase.FAILED,"error.veiled.map.panorama.stale",null);}
        }));
    }
    private boolean finishUploadIo(Grant grant, Throwable failure) {
        if (grant.cancelled || closed) return false;
        grant.busy = false;
        if (failure == null) return true;
        end(grant, Phase.FAILED, "error.veiled.map.panorama.invalid", null);
        return false;
    }
    private void end(Grant g,Phase phase,String error,MapPanoramaRef reference) {
        g.cancelled=true;grants.remove(g.id);
        var result=new Status(g.command.operation(),g.id,phase,g.file,g.offset,reference,error);
        outcomes.put(new Key(g.actor.getUUID(),g.command.operation()),new Outcome(g.command,result));
        send(g.actor, result);
        if (!ready.isCompletedExceptionally()) {
            io.run(() -> storage.delete(g.staging)).whenComplete((ignored, failure) -> {
                if (failure != null) net.methanium.veiled.Veiled.LOGGER.debug("Panorama staging cleanup deferred", failure);
            });
        }
    }
    private MapPanoramaRef selected() { var source=hostedMaps==null?null:hostedMaps.source();return source==null?null:source.definition().panorama(); }
    private boolean authorized(ServerPlayer actor,String digest) {
        var selected=selected();var draft=editor.panorama(actor.getUUID());
        return online(actor) && (selected!=null && selected.contentDigest().equals(digest) || draft!=null && draft.contentDigest().equals(digest));
    }
    public void request(ServerPlayer actor,Request request) {
        if(!roomEpoch.get().equals(request.epoch()) || !online(actor))return;
        var transfer=transfers.get(actor.getUUID());
        if (transfer != null && !current(transfer)) {
            cancel(transfer);
            transfer = null;
        }
        if(request.cancel()) {
            var queued=queuedRequests.get(actor.getUUID());if(queued!=null && queued.request().request().equals(request.request()))queuedRequests.remove(actor.getUUID());
            var credit=deferredCredits.get(actor.getUUID());if(credit!=null && credit.request().request().equals(request.request()))deferredCredits.remove(actor.getUUID());
            if(transfer!=null && transfer.first.request().equals(request.request()))cancel(transfer);return;
        }
        long tick=server.getTickCount();if(requestTick!=tick){requestTick=tick;requestCounts.clear();}
        if(requestCounts.merge(actor.getUUID(),1,Integer::sum)>POLICY.requestsPerTick()){
            if(transfer!=null && transfer.first.request().equals(request.request()))deferredCredits.put(actor.getUUID(),new PendingRequest(actor,request));
            return;
        }
        if(!authorized(actor,request.digest())) { unavailable(actor,request);return; }
        if(transfer==null || !transfer.first.request().equals(request.request())) {
            if(request.file()!=-1 || request.offset()!=0){unavailable(actor,request);return;}
            if (transfers.size() + retiring.size() + packageReleases.size() >= POLICY.transfers()) {
                if(queuedRequests.containsKey(actor.getUUID()) || queuedRequests.size()<POLICY.queuedRequests())queuedRequests.put(actor.getUUID(),new PendingRequest(actor,request));
                else unavailable(actor,request);
                return;
            }
            if(transfer!=null)cancel(transfer);
            // Reserve before queuing disk work, so an untrusted peer cannot fill the executor.
            var lease=hostedMaps!=null && selected()!=null && selected().contentDigest().equals(request.digest()) ? hostedMaps.source().retain() : null;
            Path root=lease==null?store.assetPath(request.digest()):lease.root().resolve("payload/media/panoramas/"+request.digest());
            transfer=new Transfer(actor,request,root,lease,server.getTickCount());transfers.put(actor.getUUID(),transfer);
        }
        var active=transfer;
        if(!active.first.digest().equals(request.digest()) || active.read != null || active.pending!=null)return;
        if(active.last!=null && active.last.file()==request.file() && active.last.offset()==request.offset()){
            active.pending=active.last;active.advancePending=false;return;
        }
        if(active.file!=request.file() || active.offset!=request.offset()){unavailable(actor,request);return;}
        active.touched = server.getTickCount();
        var root = active.root;
        var read = io.submitCancellable(() -> {
            byte[] manifestBytes;
            try(var input=Files.newInputStream(root.resolve("manifest.json"))){manifestBytes=input.readNBytes(PanoramaLimits.MAX_MANIFEST_BYTES+1);}
            var manifest=PanoramaManifestCodec.decode(manifestBytes);
            if(!PackageHashes.sha256(manifestBytes).equals(request.digest()))throw new IOException("Media identity mismatch");
            if(request.file()==-1)return new Chunk(request.request(),request.digest(),-1,0,manifestBytes.length,manifestBytes,"");
            var face=manifest.faces().get(request.file());
            int count=(int)Math.min(PanoramaLimits.MAX_FRAGMENT_BYTES,face.bytes()-request.offset());
            if(count<=0)throw new IOException("Invalid face offset");
            byte[] bytes=new byte[count];
            try(var file=FileChannel.open(root.resolve(face.path()),StandardOpenOption.READ)) {
                file.position(request.offset());var buffer=ByteBuffer.wrap(bytes);while(buffer.hasRemaining())if(file.read(buffer)<0)throw new IOException("Truncated media");
            }
            return new Chunk(request.request(),request.digest(),request.file(),request.offset(),(int)face.bytes(),bytes,"");
        }, () -> {});
        active.read = read;
        CompletableFuture.allOf(read.workerFinished(), read.cleanupFinished()).thenRun(() -> onLiveServer(() -> {
            active.read = null;
            if (active.cancelled) {
                if (retiring.contains(active)) {
                    releasePackage(active);
                    retiring.remove(active);
                }
                return;
            }
            if (!current(active)) {
                cancel(active);
                return;
            }

            try {
                active.pending = read.completion().join();
                active.advancePending = true;
            } catch (CompletionException failure) {
                cancel(active);
                unavailable(actor, request);
            }
        }));
    }
    private void unavailable(ServerPlayer actor,Request request) { send(actor,new Chunk(request.request(),request.digest(),-1,0,0,new byte[0],"error.veiled.map.panorama.unavailable")); }
    private boolean current(Transfer transfer) {
        return !closed && transfers.get(transfer.actor.getUUID()) == transfer && transfer.actor.connection == transfer.connection
            && roomEpoch.get().equals(transfer.first.epoch()) && authorized(transfer.actor, transfer.first.digest());
    }

    private void cancel(Transfer t) {
        if (t.cancelled) return;
        t.cancelled = true;
        transfers.remove(t.actor.getUUID(), t);
        assets.cancel(t);
        var queued=queuedRequests.get(t.actor.getUUID());if(queued!=null && queued.request().request().equals(t.first.request()))queuedRequests.remove(t.actor.getUUID());
        var credit=deferredCredits.get(t.actor.getUUID());if(credit!=null && credit.request().request().equals(t.first.request()))deferredCredits.remove(t.actor.getUUID());
        if (t.read == null) {
            releasePackage(t);
        } else {
            retiring.add(t);
            t.read.cancel();
        }
    }

    private void releasePackage(Transfer transfer) {
        if (transfer.lease == null) return;

        var release = DetachedStorageDrain.releaseAfter(
            "panorama package source", CompletableFuture.completedFuture(null), transfer.lease).settled();
        packageReleases.add(release);
        release.whenComplete((ignored, failure) -> {
            if (failure != null)
                net.methanium.veiled.Veiled.LOGGER.warn("Panorama package source release remains unresolved", failure);
        });
    }

    public void tick() {
        if(closed)return;
        packageReleases.removeIf(release -> release.state() == Future.State.SUCCESS);
        retireOutcomes();
        long tick=server.getTickCount();
        for(var pending:List.copyOf(deferredCredits.values())){
            deferredCredits.remove(pending.actor().getUUID());request(pending.actor(),pending.request());
        }
        for(var pending:List.copyOf(queuedRequests.values())){
            queuedRequests.remove(pending.actor().getUUID());request(pending.actor(),pending.request());
        }
        for(var grant:List.copyOf(grants.values()))if(tick-grant.touched>POLICY.idleTicks() || !current(grant))end(grant,Phase.CANCELLED,"error.veiled.map.panorama.stale",null);
        for(var transfer:List.copyOf(transfers.values()))if(tick-transfer.touched>POLICY.idleTicks() || !current(transfer))cancel(transfer);
        for (var transfer : List.copyOf(transfers.values())) {
            var chunk = transfer.pending;
            if (chunk == null) continue;
            assets.offer(transfer, transfer.actor, () -> chunk.byteCount() + 1024L, sender -> {
                if (transfer.pending != chunk || !current(transfer)) return false;
                sender.send(chunk);
                transfer.pending = null;
                if (transfer.advancePending) {
                    transfer.last = chunk;
                    transfer.offset = Math.addExact(transfer.offset, chunk.byteCount());
                    if (transfer.file == -1 || transfer.offset == chunk.total()) {
                        transfer.file++;
                        transfer.offset = 0;
                    }
                }
                return false;
            });
        }
        long revision=hostedMaps==null?0:hostedMaps.snapshot().selectionRevision();
        var info=new Info(roomEpoch.get(),revision,selected());
        for(var player:server.getPlayerList().getPlayers()){
            var sent=advertised.get(player.getUUID());if(sent!=null && sent.connection()==player && sent.info().equals(info))continue;
            if(tick<advertisementRetry.getOrDefault(player.getUUID(),0L))continue;
            if(send(player,info)) { advertised.put(player.getUUID(),new Advertisement(player,info));advertisementRetry.remove(player.getUUID()); }
            else advertisementRetry.put(player.getUUID(),tick+20);
        }
        advertised.keySet().removeIf(id -> server.getPlayerList().getPlayer(id)==null);
        advertisementRetry.keySet().removeIf(id -> server.getPlayerList().getPlayer(id)==null);
    }
    private void onLiveServer(Runnable callback) {
        if (!closed) server.execute(() -> {
            if (!closed) callback.run();
        });
    }

    public CompletableFuture<Void> beginShutdown() {
        if (!server.isSameThread()) throw new IllegalStateException("Panorama shutdown requires the server thread");
        if (shutdown != null) return shutdown.copy();

        closed = true;
        var reads = new ArrayList<PanoramaStorageRelease.RetiredRead>();
        var owned = new ArrayList<>(transfers.values());
        owned.addAll(retiring);
        for (var transfer : owned) {
            assets.cancel(transfer);
            var read = transfer.read;
            var returned = read == null ? CompletableFuture.<Void>completedFuture(null) : read.workerFinished();
            var discarded = read == null ? returned : read.cleanupFinished();
            reads.add(new PanoramaStorageRelease.RetiredRead(transfer.lease, returned, discarded));
            if (read != null) read.cancel();
        }
        transfers.clear();
        retiring.clear();
        grants.clear();
        outcomes.clear();
        advertised.clear();
        queuedRequests.clear();
        deferredCredits.clear();
        var releases = new ArrayList<>(packageReleases);
        releases.add(storage.release(io.drain(), reads));
        shutdown = CompletableFuture.allOf(releases.toArray(CompletableFuture[]::new));
        packageReleases.clear();
        return shutdown.copy();
    }
}
