package net.methanium.veiled.client.panorama;

import net.methanium.veiled.client.editor.*;
import net.methanium.veiled.client.setup.*;

import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.hosting.catalogue.panorama.PanoramaFace;
import net.methanium.veiled.hosting.catalogue.panorama.PanoramaLimits;
import net.methanium.veiled.hosting.catalogue.panorama.PanoramaManifest;
import net.methanium.veiled.hosting.catalogue.panorama.PanoramaManifestCodec;
import net.methanium.veiled.hosting.catalogue.panorama.PanoramaValidator;
import net.methanium.veiled.hosting.catalogue.release.MapPanoramaRef;
import net.methanium.veiled.hosting.catalogue.release.MapRelease;

import net.methanium.veiled.infrastructure.world.storage.FileTreeOps;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;

import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import javax.imageio.ImageIO;
import com.mojang.blaze3d.platform.NativeImage;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.client.*;
import net.methanium.veiled.client.panorama.minecraft.*;
import net.methanium.veiled.hosting.catalogue.*;
import net.methanium.veiled.network.payload.setup.map.PanoramaProtocol.*;
import net.methanium.veiled.infrastructure.world.*;
import net.minecraft.client.Minecraft;

public final class ClientPanoramas {
    private static final WorldIoExecutor encoder=new WorldIoExecutor("Veiled-Panorama-Encode",4);
    private static final WorldIoExecutor media=new WorldIoExecutor("Veiled-Panorama-Download",4);
    private static final LinkedHashMap<String,PanoramaTextures> textures=new LinkedHashMap<>(4,.75f,true);
    private static Info room;
    private static Info pendingRoom;
    private static Command command;
    private static UUID upload;
    private static volatile Path captureRoot;
    private static boolean captureStarted;
    private static Upload lastUpload;
    private static String status="panorama.veiled.idle";
    private static long lastProgress;
    private static long lastRetry;
    private static int creditFile=-1,creditOffset;
    private static Download download;
    private static String failedDigest;
    private static long generation;
    private static final LinkedHashSet<UUID> cancelledOperations=new LinkedHashSet<>();
    private static Path ownedCache;
    private static java.nio.channels.FileChannel cacheLock;
    private static final String CACHE_FORMAT="veiled-panorama-client-spool-v1";
    private static final class Download {
        final UUID request=UUID.randomUUID();final String digest;final UUID epoch;final long generation;
        final MapRelease release;
        volatile AutoCloseable transport;
        final long started=System.nanoTime();Path root;PanoramaManifest manifest;int file=-1,offset;boolean writing,cancelled;
        Download(String digest,UUID epoch,MapRelease release){this.digest=digest;this.epoch=epoch;this.release=release;this.generation=ClientPanoramas.generation;}
    }
    private ClientPanoramas() {}
    public static String status() { return status; }
    public static boolean busy() { return command!=null || MinecraftPanoramaCapture.busy(); }
    public static MapPanoramaRef roomReference() { return room==null?null:room.reference(); }
    public static PanoramaTextures texture(String digest) { return textures.get(digest); }
    public static void rejectTexture(PanoramaTextures texture){
        texture.reject();
        failedDigest=texture.digest();if(textures.remove(texture.digest(),texture))texture.release();
    }
    private static void send(net.minecraft.network.protocol.common.custom.CustomPacketPayload packet) {
        if(Minecraft.getInstance().getConnection()==null)return;
        try{ClientPlayNetworking.send(packet);}catch(IllegalStateException disconnected){net.methanium.veiled.Veiled.LOGGER.debug("Optional panorama request lost its connection",disconnected);}
    }
    private static synchronized Path cacheRoot() throws IOException {
        if(ownedCache!=null)return ownedCache;
        Path base=Minecraft.getInstance().gameDirectory.toPath().resolve("veiled-hosting/panorama-cache");Files.createDirectories(base);
        try(var directories=Files.list(base)){
            for(var directory:directories.filter(path -> path.getFileName().toString().matches("session-[a-f0-9-]{36}")).toList()){
                Path marker=directory.resolve(".format");
                if(Files.isSymbolicLink(directory) || !Files.isRegularFile(marker,LinkOption.NOFOLLOW_LINKS) || Files.size(marker)>128 || !Files.readString(marker).equals(CACHE_FORMAT))continue;
                try(var channel=java.nio.channels.FileChannel.open(directory.resolve(".lock"),StandardOpenOption.WRITE)){
                    var lock=channel.tryLock();if(lock==null)continue;
                    // Only abandoned process-owned spools can be removed. Active clients retain their locks.
                    try(var files=Files.list(directory)){for(var file:files.filter(path -> !path.getFileName().toString().equals(".lock")).toList())FileTreeOps.deleteTree(file);}
                    lock.release();
                }catch(java.nio.channels.OverlappingFileLockException active){continue;}
                catch(IOException maintenance){net.methanium.veiled.Veiled.LOGGER.debug("Abandoned panorama cache cleanup will retry next launch",maintenance);continue;}
                Files.deleteIfExists(directory.resolve(".lock"));Files.deleteIfExists(directory);
            }
        }
        Path directory=Files.createDirectory(base.resolve("session-"+UUID.randomUUID()));
        var channel=java.nio.channels.FileChannel.open(directory.resolve(".lock"),StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE);
        try {
            channel.lock();Files.writeString(directory.resolve(".format"),CACHE_FORMAT,StandardOpenOption.CREATE_NEW);
            cacheLock=channel;ownedCache=directory;return directory;
        }catch(IOException | RuntimeException failure){channel.close();throw failure;}
    }
    public static void edit(Action action,float yaw) {
        var view=ClientMapEditorState.view();if(view==null || busy())return;
        command=new Command(UUID.randomUUID(),view.sessionId(),view.draftRevision(),action,yaw);
        upload=null;captureStarted=false;lastUpload=null;creditFile=-1;creditOffset=0;lastProgress=lastRetry=System.nanoTime();status="panorama.veiled.awaiting_grant";send(command);
    }
    public static void status(Status response) {
        if(command==null || !command.operation().equals(response.operation())){
            if(cancelledOperations.contains(response.operation())){
                if(response.phase()==Phase.GRANTED || response.phase()==Phase.CREDIT || response.phase()==Phase.VALIDATING)send(new Finish(response.upload(),true));
                else {cancelledOperations.remove(response.operation());if(response.phase()==Phase.ATTACHED)status="panorama.veiled.attached";}
            }
            return;
        }
        lastProgress=System.nanoTime();upload=response.upload();
        switch(response.phase()) {
            case GRANTED -> {
                if(captureStarted)return;captureStarted=true;status="panorama.veiled.capturing";
                var current=command;
                encoder.supply(() -> { Files.createDirectories(cacheRoot());return Files.createTempDirectory(cacheRoot(),"capture-"); })
                    .whenComplete((root,failure) -> Minecraft.getInstance().execute(() -> {
                        if(current!=command){if(root!=null)encoder.run(() -> FileTreeOps.deleteTree(root));return;}
                        if(failure!=null){cancel();return;}captureRoot=root;
                        MinecraftPanoramaCapture.begin(root,captureFailure -> {
                            if(current!=command)return;
                            if(captureFailure!=null){failCapture("error.veiled.map.panorama.capture_failed");return;}
                            status="panorama.veiled.encoding";
                            encoder.supply(() -> {
                                var faces=new ArrayList<PanoramaFace>();
                                for(var id:PanoramaManifest.FACE_ORDER){String path="faces/"+id.toLowerCase(Locale.ROOT)+".png";Path face=root.resolve(path);faces.add(new PanoramaFace(id,path,Files.size(face),PackageHashes.sha256(face)));}
                                var manifest=new PanoramaManifest(PanoramaManifest.FORMAT,PanoramaManifest.ENCODING,PanoramaManifest.CONVENTION,PanoramaLimits.EDGE,faces);
                                byte[] bytes=PanoramaManifestCodec.encode(manifest);Files.write(root.resolve("manifest.json"),bytes);return bytes;
                            }).whenComplete((bytes,error) -> Minecraft.getInstance().execute(() -> {
                                if(current!=command)return;if(error!=null){failCapture("error.veiled.map.panorama.capture_failed");return;}
                                status="panorama.veiled.uploading";lastUpload=new Upload(upload,-1,0,bytes);send(lastUpload);
                            }));
                        });
                    }));
            }
            case CREDIT -> {
                if(captureRoot==null)return;
                if(response.file()<creditFile || response.file()==creditFile && response.offset()<=creditOffset)return;
                creditFile=response.file();creditOffset=response.offset();
                if(response.file()==6){lastUpload=null;status="panorama.veiled.validating";send(new Finish(upload,false));return;}
                if(response.file()<0)return;
                var current=command;var id=upload;var root=captureRoot;
                encoder.supply(() -> {
                    Path path=root.resolve("faces/"+PanoramaManifest.FACE_ORDER.get(response.file()).toLowerCase(Locale.ROOT)+".png");
                    try(var file=java.nio.channels.FileChannel.open(path,StandardOpenOption.READ)){
                        file.position(response.offset());int length=(int)Math.min(PanoramaLimits.MAX_FRAGMENT_BYTES,file.size()-response.offset());
                        if(length<=0)throw new IOException("Upload credit exceeds face");var bytes=java.nio.ByteBuffer.allocate(length);
                        while(bytes.hasRemaining())if(file.read(bytes)<0)throw new IOException("Truncated capture");return new Upload(id,response.file(),response.offset(),bytes.array());
                    }
                }).whenComplete((packet,failure) -> Minecraft.getInstance().execute(() -> {
                    if(current!=command)return;if(failure!=null){failCapture("error.veiled.map.panorama.capture_failed");return;}lastUpload=packet;send(packet);
                }));
            }
            case VALIDATING -> status="panorama.veiled.validating";
            case ATTACHED -> {status="panorama.veiled.attached";finishCapture();}
            case FAILED -> {status=response.error();finishCapture();}
            case CANCELLED -> {status="panorama.veiled.cancelled";finishCapture();}
        }
    }
    public static CompletableFuture<Void> encodeFace(Path root,int face,NativeImage image) {
        var started=new java.util.concurrent.atomic.AtomicBoolean();
        var result=encoder.<Void>supply(() -> {
            started.set(true);
            try(image) {
                if(!root.equals(captureRoot))throw new java.util.concurrent.CancellationException("Capture was cancelled");
                Files.createDirectories(root.resolve("faces"));
                Path file=root.resolve("faces/"+PanoramaManifest.FACE_ORDER.get(face).toLowerCase(Locale.ROOT)+".png");
                var pixels=new BufferedImage(PanoramaLimits.EDGE,PanoramaLimits.EDGE,BufferedImage.TYPE_INT_RGB);
                try {
                    for(int y=0;y<PanoramaLimits.EDGE;y++)for(int x=0;x<PanoramaLimits.EDGE;x++)pixels.setRGB(x,y,image.getPixel(x,y));
                    try(var output=new FilterOutputStream(Files.newOutputStream(file)) {
                        long count;
                        @Override public void write(byte[] b,int off,int len)throws IOException{if((count+=len)>PanoramaLimits.MAX_FACE_BYTES)throw new IOException("Encoded face byte limit");out.write(b,off,len);}
                        @Override public void write(int value)throws IOException{if(++count>PanoramaLimits.MAX_FACE_BYTES)throw new IOException("Encoded face byte limit");out.write(value);}
                    }){if(!ImageIO.write(pixels,"png",output))throw new IOException("PNG encoder unavailable");}
                }finally{pixels.flush();}
            }return null;
        });
        result.whenComplete((ignored,error) -> {if(!started.get())image.close();});return result;
    }
    public static void cancel() {
        if(command!=null){cancelledOperations.add(command.operation());while(cancelledOperations.size()>128)cancelledOperations.remove(cancelledOperations.iterator().next());}
        if(upload!=null)send(new Finish(upload,true));MinecraftPanoramaCapture.cancel();status="panorama.veiled.cancelled";finishCapture();
    }
    private static void failCapture(String error){cancel();status=error;}
    private static void finishCapture(){MinecraftPanoramaCapture.cancel();command=null;upload=null;lastUpload=null;var root=captureRoot;captureRoot=null;if(root!=null)encoder.run(() -> FileTreeOps.deleteTree(root));}
    public static void info(Info info) {
        var view=ClientRoomState.view();if(view==null){
            if(pendingRoom==null || !pendingRoom.epoch().equals(info.epoch()) || info.revision()>=pendingRoom.revision())pendingRoom=info;
            return;
        }if(!view.roomEpoch().equals(info.epoch()))return;
        if(room!=null && room.epoch().equals(info.epoch()) && room.revision()>info.revision())return;
        if(!info.equals(room))failedDigest=null;room=info;
        selectDemand();
    }
    public static void roomAccepted(){var pending=pendingRoom;pendingRoom=null;if(pending!=null)info(pending);selectDemand();}
    private static void selectDemand() {
        var view = ClientRoomState.view();
        if (room != null && (view == null || !room.epoch().equals(view.roomEpoch()))) room = null;
        var screen = Minecraft.getInstance().gui.screen();
        want(screen instanceof PanoramaPreviewScreen preview ? preview.reference() : roomReference(),
            screen instanceof PanoramaPreviewScreen preview ? preview.release() : null);
    }
    public static void tick() {
        var capturePhase=MinecraftPanoramaCapture.phase();
        if(command!=null && capturePhase!=null)status=switch(capturePhase){
            case WAITING_FOR_SCENE -> "panorama.veiled.waiting_scene";
            case CAPTURING -> "panorama.veiled.capturing";
            case ENCODING -> "panorama.veiled.encoding";
        };
        if(command!=null && System.nanoTime()-lastProgress>15_000_000_000L && System.nanoTime()-lastRetry>5_000_000_000L) {
            lastRetry=System.nanoTime();
            if(System.nanoTime()-lastProgress>120_000_000_000L){failCapture("error.veiled.map.panorama.capture_failed");}
            else if(lastUpload!=null)send(lastUpload);else if(upload!=null)send(new Finish(upload,false));else send(command);
        }
        selectDemand();
        if(download!=null && System.nanoTime()-download.started>120_000_000_000L)failDownload(download);
    }
    public static void retry() {failedDigest=null;}
    private static void want(MapPanoramaRef reference,MapRelease release) {
        var currentRoom = ClientRoomState.view();
        if (download != null && download.release == null && (currentRoom == null || !Objects.equals(download.epoch, currentRoom.roomEpoch()))) cancelDownload(download);
        String digest=reference==null?null:reference.contentDigest();
        if(download!=null && !download.digest.equals(digest))cancelDownload(download);
        if(digest==null || textures.containsKey(digest) || digest.equals(failedDigest) || download!=null)return;
        var view=ClientRoomState.view();if(view==null && release==null)return;
        var current=new Download(digest,view==null?null:view.roomEpoch(),release);download=current;
        media.supply(() -> {Files.createDirectories(cacheRoot());return Files.createTempDirectory(cacheRoot(),"download-");})
            .whenComplete((root,error) -> Minecraft.getInstance().execute(() -> {
                current.root=root;if(error!=null){failDownload(current);return;}if(current.cancelled){cleanup(current);return;}
                if(release==null)pull(current);
                else media.supply(() -> {
                    var origin=net.methanium.veiled.client.hosting.PrivateHosting.configuration().catalogueBaseUri();
                    if(origin==null)throw new IOException("Catalogue is unavailable");
                    try(var catalogue=new net.methanium.veiled.hosting.catalogue.PublishedCatalogue(origin)){
                        current.transport=catalogue;if(current.cancelled)throw new java.util.concurrent.CancellationException();
                        return catalogue.panorama(release,root,() -> current.cancelled);
                    }finally{current.transport=null;}
                }).whenComplete((manifest,failure) -> Minecraft.getInstance().execute(() -> {
                    if(current.cancelled)return;if(failure!=null){failDownload(current);return;}current.manifest=manifest;decode(current);
                }));
            }));
    }
    private static void pull(Download d){send(new Request(d.epoch,d.request,d.digest,d.file,d.offset,false));}
    public static void chunk(Chunk packet) {
        var d=download;if(d==null || d.cancelled || d.writing || !d.request.equals(packet.request()) || !d.digest.equals(packet.digest()))return;
        if(!packet.error().isEmpty()){failDownload(d);return;}
        if(packet.file()!=d.file || packet.offset()!=d.offset)return;
        d.writing=true;byte[] bytes=packet.bytes();
        media.supply(() -> {
            if(packet.file()==-1) {
                var manifest=PanoramaManifestCodec.decode(bytes);
                long total=bytes.length;for(var face:manifest.faces())total+=face.bytes();
                if(total>PanoramaLimits.MAX_ASSET_BYTES || !PackageHashes.sha256(bytes).equals(d.digest) || !Arrays.equals(bytes,PanoramaManifestCodec.encode(manifest)))throw new IOException("Invalid media manifest");
                Files.createDirectories(d.root.resolve("faces"));Files.write(d.root.resolve("manifest.json"),bytes);return manifest;
            }
            var face=d.manifest.faces().get(d.file);
            if(packet.total()!=face.bytes() || packet.offset()+bytes.length>face.bytes())throw new IOException("Face length mismatch");
            try(var file=java.nio.channels.FileChannel.open(d.root.resolve(face.path()),StandardOpenOption.CREATE,StandardOpenOption.WRITE)) {
                file.position(d.offset);var data=java.nio.ByteBuffer.wrap(bytes);while(data.hasRemaining())file.write(data);
            }return d.manifest;
        }).whenComplete((manifest,error) -> Minecraft.getInstance().execute(() -> {
            d.writing=false;if(d.cancelled)return;
            if(error!=null){failDownload(d);return;}d.manifest=manifest;d.offset+=bytes.length;
            if(d.file==-1 || d.offset==packet.total()){d.file++;d.offset=0;}
            if(d.file<6){pull(d);return;}
            send(new Request(d.epoch,d.request,d.digest,0,0,true));decode(d);
        }));
    }
    private static void decode(Download d) {
        var reference=roomReference();
        media.supply(() -> {
            PanoramaValidator.validate(d.root,d.digest);
            if(reference!=null && reference.contentDigest().equals(d.digest))net.methanium.veiled.client.hosting.MapPictures.remember(reference,d.root);
            var stacked=new NativeImage(PanoramaLimits.EDGE,PanoramaLimits.EDGE*6,false);
            try {
                // Minecraft's cubemap layers use the engine's mirrored axes, then vertically flipped PNGs.
                int[] order={1,0,3,2,4,5};
                for(int i=0;i<6;i++)try(var input=Files.newInputStream(d.root.resolve(d.manifest.faces().get(order[i]).path()));var image=NativeImage.read(input)){
                    image.copyRect(stacked,0,0,0,i*PanoramaLimits.EDGE,PanoramaLimits.EDGE,PanoramaLimits.EDGE,false,true);
                }
                return stacked;
            }catch(Throwable error){stacked.close();throw error;}
        }).whenComplete((stacked,error) -> Minecraft.getInstance().execute(() -> {
            PanoramaTextures ready=null;
            try {
                if(error!=null){failDownload(d);return;}
                if(d.cancelled || d!=download || d.generation!=generation || d.release==null && (ClientRoomState.view()==null || !Objects.equals(d.epoch,ClientRoomState.view().roomEpoch())))return;
                long started=net.methanium.veiled.client.diagnostics.ClientDiagnostics.start();
                try{ready=new PanoramaTextures(d.digest,stacked);}
                finally{net.methanium.veiled.client.diagnostics.ClientDiagnostics.finish(net.methanium.veiled.debug.client.DiagnosticStage.PANORAMA_UPLOAD,started,1);}
                if(d.cancelled || d!=download || d.generation!=generation){ready.release();ready=null;return;}
                var old=textures.put(d.digest,ready);ready=null;if(old!=null)old.release();
                while(textures.size()>2){var key=textures.keySet().iterator().next();textures.remove(key).release();}
                download=null;
            }catch(RuntimeException | OutOfMemoryError allocation){
                if(ready!=null)ready.release();if(d==download)failDownload(d);
                net.methanium.veiled.Veiled.LOGGER.warn("Panorama upload to the renderer failed; using the resource-pack background",allocation);
            }finally{if(stacked!=null)stacked.close();cleanup(d);}
        }));
    }
    private static void failDownload(Download d){failedDigest=d.digest;cancelDownload(d);}
    private static void cancelDownload(Download d){d.cancelled=true;if(download==d)download=null;if(d.epoch!=null && d.release==null)send(new Request(d.epoch,d.request,d.digest,0,0,true));
        if(d.transport!=null)try{d.transport.close();}catch(Exception closing){net.methanium.veiled.Veiled.LOGGER.debug("Cancelled panorama transport close failed",closing);}cleanup(d);}
    private static void cleanup(Download d){if(d.root!=null)media.run(() -> FileTreeOps.deleteTree(d.root));}
    public static void reload(){ClientPanoramaPresentation.reload();net.methanium.veiled.client.diagnostics.RoomDiagnosticScene.changed();if(command!=null)cancel();generation++;if(download!=null)cancelDownload(download);textures.values().forEach(PanoramaTextures::release);textures.clear();failedDigest=null;net.methanium.veiled.client.hosting.MapPictures.retry();}
    public static void disconnect(){cancel();room=null;pendingRoom=null;reload();ClientPanoramaPresentation.disconnect();cancelledOperations.clear();}
    public static void shutdown(){
        Minecraft.getInstance().gameRenderer.gameRenderState().guiRenderState.reset();
        disconnect();CompletableFuture.allOf(encoder.drain(),media.drain()).whenComplete((ignored,failure) -> {
            try{if(cacheLock!=null)cacheLock.close();if(ownedCache!=null)FileTreeOps.deleteTree(ownedCache);}
            catch(IOException maintenance){net.methanium.veiled.Veiled.LOGGER.debug("Panorama cache cleanup will retry next launch",maintenance);}
        });
    }
}
