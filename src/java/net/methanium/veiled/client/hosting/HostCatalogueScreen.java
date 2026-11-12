package net.methanium.veiled.client.hosting;

import java.nio.file.Files;
import java.util.*;
import net.methanium.veiled.client.screen.MapViewerScreen;
import net.methanium.veiled.hosting.HostCompatibility;
import net.methanium.veiled.hosting.catalogue.*;
import net.methanium.veiled.hosting.protocol.*;
import net.methanium.veiled.map.cartography.CartographyLimits;
import net.methanium.veiled.network.CartographyCodec;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class HostCatalogueScreen extends Screen {
    private enum Installation { REMOTE, INSTALLED_UNVERIFIED, INSTALLED_VALID, INSTALLED_DAMAGED }
    private record Catalogue(List<MapFamily> families,List<MapRelease> local,Map<String,Installation> installed,String warning,Throwable remoteFailure) {}
    private final MapCatalogueModel catalogueModel=new MapCatalogueModel();
    private final Screen parent;
    private final boolean roomSelection;
    private boolean clearOverrides;
    private net.methanium.veiled.network.payload.setup.SelectHostedMapPayload pendingSelection;
    private List<MapRelease> releases=List.of();
    private Map<String,Installation> installed=Map.of();
    private SharingMode sharing=SharingMode.LAN_ONLY;
    private AdmissionPolicy admission=AdmissionPolicy.HOST_APPROVAL;
    private boolean requested,busy;
    private String status="hosting.veiled.loading_maps";
    private int page;
    private String selectedId;
    private long generation;
    private HostController launch;
    private net.methanium.veiled.hosting.transport.OwnedResources contentWork;
    private net.methanium.veiled.map.cartography.CartographyDefinition previewDocument;
    private MapRelease previewRelease;
    private Button start,preview,panoramaPreview,repair;
    private net.methanium.veiled.client.voice.RoomVoiceFooter voiceFooter;
    private Component startBlocker;
    private final java.util.concurrent.atomic.AtomicBoolean cancelled=new java.util.concurrent.atomic.AtomicBoolean();
    public HostCatalogueScreen(Screen parent) { this(parent, false); }
    public HostCatalogueScreen(Screen parent, boolean roomSelection) {
        super(Component.translatable("screen.veiled.host.select_map")); this.parent=parent; this.roomSelection=roomSelection;
    }
    public boolean roomSelection() { return roomSelection; }
    @Override public boolean isPauseScreen() { return false; }
    @Override protected void init() {
        if (!requested) { requested=true; load(); }
        if(roomSelection)voiceFooter=net.methanium.veiled.client.voice.RoomVoiceFooter.add(this,width,height-64,this::addRenderableWidget);
        int x=Math.max(8,width/2-170),w=Math.min(340,width-16);
        var policyText=new MultiLineTextWidget(x,0,Component.translatable(roomSelection ? "hosting.veiled.room_selection_help"
            : "hosting.veiled.policy."+admission.name().toLowerCase(Locale.ROOT)+".description"),font).setMaxWidth(w);
        int bottom=height-(roomSelection?172:148)-policyText.getHeight();
        int rows=Math.max(1,(bottom-34)/24);
        page=Math.min(page,Math.max(0,(releases.size()-1)/rows));
        int first=page*rows;
        for (int i=first;i<Math.min(releases.size(),first+rows);i++) {
            var release=releases.get(i);
            String suffix="hosting.veiled.installation."+installation(release).name().toLowerCase(Locale.ROOT);
            var label=Component.literal((release.equals(selected())?"> ":"")+release.displayName()+" · "+catalogueModel.label(release)+" / "+release.capacity()+" / ").append(Component.translatable(suffix));
            var button=addRenderableWidget(Button.builder(label,ignored -> { selectedId=release.releaseId(); rebuildWidgets(); }).bounds(x,26+(i-first)*24,w,20).build());
            button.setTooltip(Tooltip.create(Component.literal(release.description()).append("\n").append(Component.translatable("hosting.veiled.release_revisions",
                release.selection().metadataRevision(),release.selection().artifactRevision())).append("\n"+release.selection().archiveSha256())
                .append("\n").append(Component.translatable("hosting.veiled.download_size",release.archiveBytes()/1024))
                .append(updateDescription(release))));
        }
        addRenderableWidget(Button.builder(Component.literal("<"),ignored -> { page--; rebuildWidgets(); }).bounds(x,bottom,30,20).build()).active=page>0&&!busy;
        addRenderableWidget(Button.builder(Component.literal(">"),ignored -> { page++; rebuildWidgets(); }).bounds(x+w-30,bottom,30,20).build()).active=first+rows<releases.size()&&!busy;
        preview=addRenderableWidget(Button.builder(Component.translatable("hosting.veiled.preview"),ignored -> preview()).bounds(x+36,bottom,(w-76)/2,20).build());
        panoramaPreview=addRenderableWidget(Button.builder(Component.translatable("panorama.veiled.preview"),ignored -> {
            var release=selected();if(release!=null && release.panorama()!=null)minecraft.gui.setScreen(net.methanium.veiled.client.screen.RoomNavigation.child(
                new net.methanium.veiled.client.panorama.PanoramaPreviewScreen(this,release.panorama().reference(),false,release)));
        }).bounds(x+40+(w-76)/2,bottom,(w-76)/2,20).build());
        if (!roomSelection) {
        addRenderableWidget(Button.builder(modeLabel(),ignored -> {
            sharing=SharingMode.values()[(sharing.ordinal()+1)%SharingMode.values().length];
            if (!PrivateHosting.configuration().relayConfigured()) sharing=SharingMode.LAN_ONLY;
            rebuildWidgets();
        }).bounds(x,bottom+24,(w-4)/2,20).build()).active=!busy;
        addRenderableWidget(Button.builder(Component.translatable("hosting.veiled.policy."+admission.name().toLowerCase(Locale.ROOT)),ignored -> {
            admission=AdmissionPolicy.values()[(admission.ordinal()+1)%AdmissionPolicy.values().length];
            rebuildWidgets();
        }).bounds(x+(w+4)/2,bottom+24,(w-4)/2,20).build()).active=!busy;
        } else addRenderableWidget(Button.builder(Component.translatable(clearOverrides ? "hosting.veiled.clear_overrides" : "hosting.veiled.preserve_overrides"), ignored -> {
            clearOverrides = !clearOverrides; rebuildWidgets();
        }).bounds(x,bottom+24,w,20).build()).active=!busy;
        start=addRenderableWidget(Button.builder(Component.translatable(roomSelection ? "hosting.veiled.select_installed" : "hosting.veiled.host_this_version"),ignored -> start()).bounds(x,bottom+48,(w-4)/2,20).build());
        var cancelButton=addRenderableWidget(Button.builder(Component.translatable(roomSelection?"hosting.veiled.keep_current":"gui.cancel"),ignored -> onClose()).bounds(x+(w+4)/2,bottom+48,(w-4)/2,20).build());
        if(!roomSelection) {
            start.setWidth((w-8)/3);
            addRenderableWidget(Button.builder(Component.translatable("hosting.veiled.resume_room"),ignored ->
                minecraft.gui.setScreen(new RoomProfilesScreen(this,sharing,admission))).bounds(x+(w-8)/3+4,bottom+48,(w-8)/3,20).build()).active=!busy;
            cancelButton.setX(x+2*((w-8)/3+4));cancelButton.setWidth((w-8)/3);
        }
        repair=addRenderableWidget(Button.builder(Component.translatable(roomSelection?"hosting.veiled.cancel_selection":"hosting.veiled.repair"),ignored -> {
            if(roomSelection){if(ClientHostedMapProgress.active())ClientHostedMapProgress.cancel();else selectInRoom();}else repair();
        }).bounds(x,bottom+72,(w-4)/2,20).build());
        addRenderableWidget(Button.builder(Component.translatable("hosting.veiled.versions"),ignored -> versions()).bounds(x+(w+4)/2,bottom+72,(w-4)/2,20).build()).active=selected()!=null&&!busy;
        policyText.setY(repair.getY()+repair.getHeight()+8);
        addRenderableWidget(policyText);
        update();
    }
    private Component modeLabel() { return Component.translatable("hosting.veiled.sharing."+sharing.name().toLowerCase(Locale.ROOT)); }
    private void update() {
        MapRelease selected=selected();
        var mismatches=selected==null?List.<MapCompatibility.Mismatch>of():selected.compatibility().mismatches(HostCompatibility.current(selected.compatibility().requiredStemIds()));
        boolean compatible=selected!=null && mismatches.isEmpty();
        startBlocker=busy || !roomSelection && PrivateHosting.busy()?Component.translatable("hosting.veiled.busy")
            : !minecraft.allowsMultiplayer()?Component.translatable("hosting.veiled.multiplayer_disabled")
            : selected==null?Component.translatable("hosting.veiled.no_selected_map")
            : !compatible?Component.translatable("hosting.veiled.compatibility_mismatch",Component.translatable("hosting.veiled.compatibility."+mismatches.getFirst().category())):null;
        start.active=startBlocker==null;
        if (roomSelection) {
            boolean cached = selected != null && installation(selected)==Installation.INSTALLED_VALID;
            start.setMessage(Component.translatable(pendingSelection != null ? "hosting.veiled.retry_selection"
                : cached ? "hosting.veiled.select_installed" : "hosting.veiled.download_and_select"));
            if (pendingSelection != null) start.active = true;
        }
        preview.active=!busy && selected!=null && selected.preview()!=null;
        panoramaPreview.active=!busy && selected!=null && selected.panorama()!=null;
        repair.active=!busy && compatible && installation(selected)!=Installation.REMOTE && PrivateHosting.configuration().catalogueBaseUri()!=null && !PrivateHosting.busy() && !roomSelection;
        if(roomSelection){
            boolean active=ClientHostedMapProgress.active();
            repair.setMessage(Component.translatable(active?"hosting.veiled.cancel_selection":"hosting.veiled.repair"));
            repair.active=active?ClientHostedMapProgress.view().cancellable():compatible&&!busy&&installation(selected)!=Installation.REMOTE;
        }
        var explanation=startBlocker==null?Component.translatable("hosting.veiled.choose_map"):startBlocker.copy();
        for (var mismatch:mismatches) explanation.append("\n").append(Component.translatable("hosting.veiled.compatibility_detail",
            Component.translatable("hosting.veiled.compatibility."+mismatch.category()),mismatch.required(),mismatch.installed()));
        start.setTooltip(Tooltip.create(explanation));
    }
    private Installation installation(MapRelease release) {
        return release==null?Installation.REMOTE:installed.getOrDefault(release.selection().archiveSha256(),Installation.REMOTE);
    }
    private Component updateDescription(MapRelease release) {
        var family=catalogueModel.family(release);
        if(family==null)return Component.empty();
        var recommended=MapCatalogueModel.recommended(family);
        var current=family.releases().stream().filter(v -> installation(v.release())==Installation.INSTALLED_VALID)
            .max(Comparator.comparingLong(IndexedMapRelease::publicationSequence));
        if(current.isEmpty() || recommended.isEmpty() || current.get().release().equals(recommended.get().release()))return Component.empty();
        return Component.literal("\n").append(Component.translatable("hosting.veiled.update_available",
            current.get().versionLabel(),recommended.get().versionLabel()));
    }
    private MapRelease selected() { return releases.stream().filter(r -> r.releaseId().equals(selectedId)).findFirst().orElse(releases.isEmpty()?null:releases.getFirst()); }
    private void versions() {
        var release=selected();if(release==null)return;
        var family=catalogueModel.family(release);
        if(family==null)return;
        minecraft.gui.setScreen(net.methanium.veiled.client.screen.RoomNavigation.child(new MapVersionsScreen(this,family,chosen -> {
            catalogueModel.choose(family,chosen);selectedId=chosen.releaseId();releases=catalogueModel.rows();
        })));
    }
    private void load() {
        var resources=beginContent();
        long request=++generation;
        var work=net.methanium.veiled.client.diagnostics.ClientDiagnostics.beginWork();
        PrivateHosting.content().supply(() -> {
            var local=PrivateHosting.packages().installed(); var pinned=new HashMap<String,Installation>();
            for (var release : local) {
                var expected=HostCompatibility.current(release.compatibility().requiredStemIds());
                var state=Installation.INSTALLED_UNVERIFIED;
                if(release.compatibility().equals(expected)) {
                    try(var lease=PrivateHosting.packages().acquire(release.selection(),expected)){state=Installation.INSTALLED_VALID;}
                    catch(java.io.IOException | RuntimeException damaged){state=Installation.INSTALLED_DAMAGED;}
                }
                pinned.put(release.selection().archiveSha256(),state);
            }
            List<MapFamily> families=List.of();
            String warning="hosting.veiled.choose_map";
            Throwable remoteFailure=null;
            if (PrivateHosting.configuration().catalogueBaseUri()!=null) {
                try (var catalogue=new net.methanium.veiled.hosting.catalogue.PublishedCatalogue(PrivateHosting.configuration().catalogueBaseUri())) {
                    resources.own(catalogue);
                    var accepted=new ArrayList<MapFamily>();
                    for(var family:catalogue.families()) {
                        boolean conflict=false;
                        for(var version:family.releases())if(local.contains(version.release())) {
                            try {PrivateHosting.packages().rememberProvenance(family,version.release());}
                            catch(java.io.IOException invalid){conflict=true;warning="hosting.veiled.provenance_conflict";}
                        }
                        if(!conflict)accepted.add(family);
                    }
                    families=List.copyOf(accepted);
                } catch (Exception failure) { warning="hosting.veiled.catalogue_offline"; remoteFailure=failure; }
            }
            return new Catalogue(families,local,Map.copyOf(pinned),warning,remoteFailure);
        }).whenComplete((catalogue,failure) -> {
            var cause=net.methanium.veiled.client.diagnostics.WorkOutcome.unwrap(failure);
            if(cause==null && catalogue!=null)cause=catalogue.remoteFailure();
            net.methanium.veiled.client.diagnostics.ClientDiagnostics.completeWork(net.methanium.veiled.debug.client.DiagnosticStage.MAP_CATALOGUE_LOOKUP,work,
                catalogue==null?0:catalogue.families().size(),net.methanium.veiled.client.diagnostics.WorkOutcome.of(cause),
                net.methanium.veiled.debug.client.DiagnosticFailurePoint.MAP_CATALOGUE_LOOKUP,cause);
            minecraft.execute(() -> {
            if (request!=generation || cancelled.get()) return;
            if (failure!=null) status="hosting.veiled.install_failed";
            else {
                catalogueModel.update(catalogue.families(),catalogue.local());
                if(roomSelection && selectedId==null) {
                    var host=PrivateHosting.host();
                    var committed=host==null || host.context()==null?null:host.context().advertisement().get();
                    if(committed!=null) {
                        selectedId=committed.releaseId();
                        for(var family:catalogue.families())for(var version:family.releases())
                            if(version.release().releaseId().equals(selectedId) && version.release().selection().equals(committed.selection()))
                                catalogueModel.choose(family,version.release());
                    }
                }
                releases=catalogueModel.rows(); installed=catalogue.installed(); status=releases.isEmpty()?"hosting.veiled.no_maps":catalogue.warning();
            }
            if(minecraft.gui.screen()==this)rebuildWidgets();
            });
        });
    }
    private void start() {
        if (roomSelection) { selectInRoom(); return; }
        MapRelease release=selected(); if (release==null || busy) return;
        PrivateHosting.startHost(release,sharing,admission,this); launch=PrivateHosting.host(); busy=launch!=null; update();
    }
    private void selectInRoom() {
        if (pendingSelection != null) {
            net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(pendingSelection); return;
        }
        var release = selected();
        var room = net.methanium.veiled.client.ClientRoomState.view();
        if (release == null || room == null || busy) return;
        pendingSelection = new net.methanium.veiled.network.payload.setup.SelectHostedMapPayload(room.roomEpoch(), UUID.randomUUID(),
            room.selectionRevision(), room.configRevision(), release.releaseId(), release.selection(), clearOverrides);
        busy = true; status = "hosting.veiled.selecting";
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(pendingSelection); update();
    }
    public void selectionResult(net.methanium.veiled.network.payload.setup.SetupApplyResultPayload result) {
        if (pendingSelection == null || !pendingSelection.operationId().equals(result.operationId())) return;
        if(result.errorKey().isEmpty()){
            var cached=new HashMap<>(installed);cached.put(pendingSelection.selection().archiveSha256(),Installation.INSTALLED_VALID);installed=Map.copyOf(cached);
        }
        pendingSelection = null; busy = false;
        status = result.errorKey().isEmpty() ? "hosting.veiled.selection_committed" : result.errorKey();
        rebuildWidgets();
    }
    private void preview() {
        MapRelease release=selected(); if (release==null || release.preview()==null) return;
        var resources=beginContent();
        long request=++generation; busy=true; update();
        PrivateHosting.content().supply(() -> {
            if (installation(release)==Installation.INSTALLED_VALID) {
                try (var lease=PrivateHosting.packages().acquire(release.selection(),HostCompatibility.current(release.compatibility().requiredStemIds()))) {
                    var path=lease.root().resolve(release.preview().path());
                    if (Files.size(path)>CartographyLimits.DOCUMENT_BYTES) throw new java.io.IOException("Preview size limit");
                    return CartographyCodec.decode(Files.readAllBytes(path));
                }
            }
            if (PrivateHosting.configuration().catalogueBaseUri()==null) throw new java.io.IOException("Catalogue unavailable");
            try (var catalogue=new net.methanium.veiled.hosting.catalogue.PublishedCatalogue(PrivateHosting.configuration().catalogueBaseUri())) {
                resources.own(catalogue);return catalogue.preview(release);
            }
        }).whenComplete((document,failure) -> minecraft.execute(() -> {
            if (request!=generation || cancelled.get()) return;
            busy=false; if (failure!=null) { status="hosting.veiled.preview_failed"; update(); }
            else {previewDocument=document;previewRelease=release;}
        }));
    }
    private void repair() {
        var release=selected(); if (release==null || busy) return;
        var resources=beginContent();
        busy=true; status="hosting.veiled.state.installing"; update(); long request=++generation;
        PrivateHosting.content().supply(() -> {
            var expected=HostCompatibility.current(release.compatibility().requiredStemIds());
            if (!release.compatibility().equals(expected)) throw new java.io.IOException("Incompatible map release");
            try (var catalogue=new net.methanium.veiled.hosting.catalogue.PublishedCatalogue(PrivateHosting.configuration().catalogueBaseUri())) {
                resources.own(catalogue);
                MapRelease pinned=catalogue.authenticate(release);
                try (var lease=PrivateHosting.packages().acquire(pinned.selection(),expected)) { return pinned.selection(); }
                catch (java.io.IOException damaged) {
                    if (cancelled.get()) throw new java.util.concurrent.CancellationException();
                    try (var installer=new net.methanium.veiled.map.packageio.MapPackageInstaller(PrivateHosting.configuration().catalogueBaseUri(),PrivateHosting.packageRoot(),PrivateHosting.packages())) {
                        resources.own(installer);
                        try(var prepared=installer.prepare(pinned,expected,cancelled::get,ignored -> {},ignored -> {})) {
                            if(cancelled.get())throw new java.util.concurrent.CancellationException();
                            PrivateHosting.packages().repairValidated(prepared,pinned,expected);
                            try(var verified=PrivateHosting.packages().acquire(pinned.selection(),expected)){return verified.selection();}
                        }
                    }
                }
            }
        }).whenComplete((selection,failure) -> minecraft.execute(() -> {
            if (request!=generation || cancelled.get()) return;
            busy=false; status=failure==null?"hosting.veiled.choose_map":"hosting.veiled.install_failed";
            if(failure==null)load();else update();
        }));
    }
    private net.methanium.veiled.hosting.transport.OwnedResources beginContent() {
        if(contentWork!=null)contentWork.close();
        contentWork=new net.methanium.veiled.hosting.transport.OwnedResources();
        return contentWork;
    }
    @Override public void tick() {
        if(previewDocument!=null && minecraft.gui.screen()==this) {
            var document=previewDocument;var release=previewRelease;previewDocument=null;previewRelease=null;
            minecraft.gui.setScreen(net.methanium.veiled.client.screen.RoomNavigation.child(MapViewerScreen.catalogue(document,release.preview().sha256(),this)));
            return;
        }
        if(voiceFooter!=null)voiceFooter.tick();
        if (launch!=null) {
            if (launch.state()==HostController.State.FAILED || launch.state()==HostController.State.CLOSED) { status=launch.error()==null?"hosting.veiled.stopped":launch.error(); busy=false; launch=null; }
            else status="hosting.veiled.state."+launch.state().name().toLowerCase(Locale.ROOT);
        }
        update();
    }
    @Override public void onClose() {
        generation++; cancelled.set(true);previewDocument=null;previewRelease=null;
        if(contentWork!=null)contentWork.close();
        if (launch!=null && launch.state()!=HostController.State.RUNNING) launch.close(); minecraft.gui.setScreen(parent);
    }
    @Override public void extractRenderState(GuiGraphicsExtractor graphics,int mouseX,int mouseY,float delta) {
        super.extractRenderState(graphics,mouseX,mouseY,delta);
        graphics.centeredText(font,title,width/2,12,0xFFFFFFFF);
        int lineY=height-40;
        if(roomSelection && ClientHostedMapProgress.active()){
            for(var line:font.split(ClientHostedMapProgress.label(),Math.min(340,width-16))){graphics.text(font,line,Math.max(8,width/2-170),lineY,0xFFFFFFFF,false);lineY+=font.lineHeight+2;}
            return;
        }
        for (var line:font.split(startBlocker==null || launch!=null?Component.translatable(status):startBlocker,Math.min(340,width-16))) {
            graphics.text(font,line,Math.max(8,width/2-170),lineY,0xFFFFFFFF,false); lineY+=font.lineHeight+2;
        }
        if (launch!=null && launch.state()==HostController.State.INSTALLING) graphics.centeredText(font,
            Component.translatable("hosting.veiled.download_progress",launch.downloaded()/1024,launch.release().archiveBytes()/1024),width/2,height-26,0xFFFFFFFF);
    }
}
