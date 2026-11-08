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
    private record Catalogue(List<MapRelease> releases,Set<String> installed,String warning) {}
    private final Screen parent;
    private List<MapRelease> releases=List.of();
    private Set<String> installed=Set.of();
    private SharingMode sharing=SharingMode.LAN_ONLY;
    private AdmissionPolicy admission=AdmissionPolicy.HOST_APPROVAL;
    private boolean requested,busy;
    private String status="hosting.veiled.loading_maps";
    private int selected,page;
    private long generation;
    private HostController launch;
    private Button start,preview,repair;
    private final java.util.concurrent.atomic.AtomicBoolean cancelled=new java.util.concurrent.atomic.AtomicBoolean();
    public HostCatalogueScreen(Screen parent) { super(Component.translatable("screen.veiled.host.select_map")); this.parent=parent; }
    @Override protected void init() {
        if (!requested) { requested=true; load(); }
        int x=Math.max(8,width/2-170),w=Math.min(340,width-16);
        int rows=Math.max(1,(height-188)/24),first=page*rows;
        for (int i=first;i<Math.min(releases.size(),first+rows);i++) {
            int index=i; var release=releases.get(i);
            String suffix=installed.contains(release.selection().archiveSha256())?"screen.veiled.host.installed":"screen.veiled.host.download";
            var label=Component.literal((i==selected?"> ":"")+release.displayName()+" / "+release.capacity()+" / ").append(Component.translatable(suffix));
            var button=addRenderableWidget(Button.builder(label,ignored -> { selected=index; rebuildWidgets(); }).bounds(x,34+(i-first)*24,w,20).build());
            button.setTooltip(Tooltip.create(Component.literal(release.description()+"\n"+release.selection().archiveSha256())));
        }
        int bottom=height-150;
        addRenderableWidget(Button.builder(Component.literal("<"),ignored -> { page--; rebuildWidgets(); }).bounds(x,bottom,30,20).build()).active=page>0&&!busy;
        addRenderableWidget(Button.builder(Component.literal(">"),ignored -> { page++; rebuildWidgets(); }).bounds(x+w-30,bottom,30,20).build()).active=first+rows<releases.size()&&!busy;
        preview=addRenderableWidget(Button.builder(Component.translatable("hosting.veiled.preview"),ignored -> preview()).bounds(x+36,bottom,w-72,20).build());
        addRenderableWidget(Button.builder(modeLabel(),ignored -> {
            sharing=SharingMode.values()[(sharing.ordinal()+1)%SharingMode.values().length];
            if (!PrivateHosting.configuration().relayConfigured()) sharing=SharingMode.LAN_ONLY;
            rebuildWidgets();
        }).bounds(x,bottom+24,(w-4)/2,20).build()).active=!busy;
        addRenderableWidget(Button.builder(Component.translatable("hosting.veiled.policy."+admission.name().toLowerCase(Locale.ROOT)),ignored -> {
            admission=AdmissionPolicy.values()[(admission.ordinal()+1)%AdmissionPolicy.values().length];
            rebuildWidgets();
        }).bounds(x+(w+4)/2,bottom+24,(w-4)/2,20).build()).active=!busy;
        start=addRenderableWidget(Button.builder(Component.translatable("menu.veiled.host"),ignored -> start()).bounds(x,bottom+48,(w-4)/2,20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.cancel"),ignored -> onClose()).bounds(x+(w+4)/2,bottom+48,(w-4)/2,20).build());
        repair=addRenderableWidget(Button.builder(Component.translatable("hosting.veiled.repair"),ignored -> repair()).bounds(x,bottom+72,w,20).build());
        update();
    }
    private Component modeLabel() { return Component.translatable("hosting.veiled.sharing."+sharing.name().toLowerCase(Locale.ROOT)); }
    private void update() {
        MapRelease selected=selected();
        boolean compatible=selected!=null && selected.compatibility().equals(HostCompatibility.current(selected.compatibility().requiredStemIds()));
        start.active=!busy && selected!=null && !PrivateHosting.busy() && minecraft.allowsMultiplayer()
            && compatible;
        preview.active=!busy && selected!=null && selected.preview()!=null;
        repair.active=!busy && compatible && installed.contains(selected.selection().archiveSha256()) && PrivateHosting.configuration().catalogueBaseUri()!=null && !PrivateHosting.busy();
        start.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.translatable(start.active?"hosting.veiled.choose_map":"hosting.veiled.incompatible")));
    }
    private MapRelease selected() { return releases.isEmpty()?null:releases.get(Math.min(selected,releases.size()-1)); }
    private void load() {
        long request=++generation;
        PrivateHosting.content().supply(() -> {
            var local=PrivateHosting.packages().installed(); var merged=new LinkedHashMap<String,MapRelease>(); var pinned=new HashSet<String>();
            for (var release : local) { merged.put(release.selection().archiveSha256(),release); pinned.add(release.selection().archiveSha256()); }
            String warning="hosting.veiled.choose_map";
            if (PrivateHosting.configuration().catalogueBaseUri()!=null) {
                try (var catalogue=new net.methanium.veiled.hosting.catalogue.PublishedCatalogue(PrivateHosting.configuration().catalogueBaseUri())) {
                    for (var release : catalogue.list()) merged.putIfAbsent(release.selection().archiveSha256(),release);
                } catch (Exception failure) { warning="hosting.veiled.catalogue_offline"; }
            }
            return new Catalogue(List.copyOf(merged.values()),Set.copyOf(pinned),warning);
        }).whenComplete((catalogue,failure) -> minecraft.execute(() -> {
            if (request!=generation || minecraft.gui.screen()!=this) return;
            if (failure!=null) status="hosting.veiled.install_failed";
            else { releases=catalogue.releases(); installed=catalogue.installed(); status=releases.isEmpty()?"hosting.veiled.no_maps":catalogue.warning(); }
            rebuildWidgets();
        }));
    }
    private void start() {
        MapRelease release=selected(); if (release==null || busy) return;
        PrivateHosting.startHost(release,sharing,admission,this); launch=PrivateHosting.host(); busy=launch!=null; update();
    }
    private void preview() {
        MapRelease release=selected(); if (release==null || release.preview()==null) return;
        long request=++generation; busy=true; update();
        PrivateHosting.content().supply(() -> {
            if (installed.contains(release.selection().archiveSha256())) {
                try (var lease=PrivateHosting.packages().acquire(release.selection(),HostCompatibility.current(release.compatibility().requiredStemIds()))) {
                    var path=lease.root().resolve(release.preview().path());
                    if (Files.size(path)>CartographyLimits.DOCUMENT_BYTES) throw new java.io.IOException("Preview size limit");
                    return CartographyCodec.decode(Files.readAllBytes(path));
                }
            }
            if (PrivateHosting.configuration().catalogueBaseUri()==null) throw new java.io.IOException("Catalogue unavailable");
            try (var catalogue=new net.methanium.veiled.hosting.catalogue.PublishedCatalogue(PrivateHosting.configuration().catalogueBaseUri())) { return catalogue.preview(release); }
        }).whenComplete((document,failure) -> minecraft.execute(() -> {
            if (request!=generation || minecraft.gui.screen()!=this) return;
            busy=false; if (failure!=null) { status="hosting.veiled.preview_failed"; update(); }
            else minecraft.gui.setScreen(MapViewerScreen.catalogue(document,release.preview().sha256(),this));
        }));
    }
    private void repair() {
        var release=selected(); if (release==null || busy) return;
        busy=true; status="hosting.veiled.state.installing"; update(); long request=++generation;
        PrivateHosting.content().supply(() -> {
            var expected=HostCompatibility.current(release.compatibility().requiredStemIds());
            if (!release.compatibility().equals(expected)) throw new java.io.IOException("Incompatible map release");
            try (var catalogue=new net.methanium.veiled.hosting.catalogue.PublishedCatalogue(PrivateHosting.configuration().catalogueBaseUri())) {
                MapRelease pinned=catalogue.authenticate(release);
                try (var lease=PrivateHosting.packages().acquire(pinned.selection(),expected)) { return pinned.selection(); }
                catch (java.io.IOException damaged) {
                    if (cancelled.get()) throw new java.util.concurrent.CancellationException();
                    PrivateHosting.packages().remove(pinned.selection().archiveSha256());
                    try (var installer=new net.methanium.veiled.map.packageio.MapPackageInstaller(PrivateHosting.configuration().catalogueBaseUri(),PrivateHosting.packageRoot(),PrivateHosting.packages())) {
                        return installer.install(pinned,expected,cancelled::get,ignored -> {});
                    }
                }
            }
        }).whenComplete((selection,failure) -> minecraft.execute(() -> {
            if (request!=generation || minecraft.gui.screen()!=this) return;
            busy=false; status=failure==null?"hosting.veiled.choose_map":"hosting.veiled.install_failed"; update();
        }));
    }
    @Override public void tick() {
        if (launch!=null) {
            if (launch.state()==HostController.State.FAILED || launch.state()==HostController.State.CLOSED) { status=launch.error()==null?"hosting.veiled.stopped":launch.error(); busy=false; launch=null; }
            else status="hosting.veiled.state."+launch.state().name().toLowerCase(Locale.ROOT);
        }
        update();
    }
    @Override public void onClose() {
        generation++; cancelled.set(true); if (launch!=null && launch.state()!=HostController.State.RUNNING) launch.close(); minecraft.gui.setScreen(parent);
    }
    @Override public void extractRenderState(GuiGraphicsExtractor graphics,int mouseX,int mouseY,float delta) {
        super.extractRenderState(graphics,mouseX,mouseY,delta);
        graphics.centeredText(font,title,width/2,12,0xFFFFFFFF);
        graphics.centeredText(font,Component.translatable(status),width/2,height-40,0xFFFFFFFF);
        if (launch!=null && launch.state()==HostController.State.INSTALLING) graphics.centeredText(font,
            Component.translatable("hosting.veiled.download_progress",launch.downloaded()/1024,launch.release().archiveBytes()/1024),width/2,height-26,0xFFFFFFFF);
    }
}
