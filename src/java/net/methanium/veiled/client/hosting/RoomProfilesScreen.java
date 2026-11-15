package net.methanium.veiled.client.hosting;

import java.util.*;
import net.methanium.veiled.hosting.HostLaunchRequest;
import net.methanium.veiled.hosting.catalogue.InstalledMapSelection;
import net.methanium.veiled.hosting.protocol.*;
import net.methanium.veiled.server.hosting.*;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

final class RoomProfilesScreen extends Screen {
    private record Saved(RoomProfileRepository.Profile profile, String release, InstalledMapSelection selection, String mapName) {}
    private record Loaded(List<Saved> profiles, boolean partial) {}
    private final Screen parent;
    private final SharingMode sharing;
    private final AdmissionPolicy admission;
    private List<Saved> profiles = List.of();
    private UUID selected;
    private boolean requested, loading = true;
    private String status = "hosting.veiled.profiles.loading";
    private int page;
    private EditBox name;
    RoomProfilesScreen(Screen parent, SharingMode sharing, AdmissionPolicy admission) {
        super(Component.translatable("hosting.veiled.resume_room")); this.parent=parent; this.sharing=sharing; this.admission=admission;
    }
    private RoomProfileRepository repository() {
        return new RoomProfileRepository(PrivateHosting.storageRoot().resolve("profiles").resolve(minecraft.getUser().getProfileId().toString()));
    }
    @Override protected void init() {
        if (!requested) {
            requested=true;
            var repository=repository();
            PrivateHosting.content().supply(() -> {
                var result=new ArrayList<Saved>(); boolean partial=false;
                var installed=PrivateHosting.packages().installed();
                for (var profile : repository.list()) {
                    try {
                        var state=new HostedRoomStateStore(repository.path(profile).resolve("room.json")).load();
                        String mapName=installed.stream().filter(value -> value.selection().equals(state.selection())
                            && value.releaseId().equals(state.releaseId())).map(value -> value.displayName()).findFirst().orElse(null);
                        result.add(new Saved(profile, state.releaseId(), state.selection(), mapName));
                    } catch (Exception failure) { partial=true; result.add(new Saved(profile, null, null, null)); }
                }
                return new Loaded(List.copyOf(result), partial);
            }).whenComplete((loaded, failure) -> minecraft.execute(() -> {
                loading=false;
                if (failure != null) status="hosting.veiled.profiles.failed";
                else {
                    profiles=loaded.profiles();
                    status=loaded.partial() ? "hosting.veiled.profiles.partial" : profiles.isEmpty() ? "hosting.veiled.profiles.empty" : "";
                }
                if (minecraft.gui.screen() == this) rebuildWidgets();
            }));
        }
        int rows=Math.max(1,(height-110)/24), w=Math.min(360,width-16), x=(width-w)/2;
        for(int i=page*rows;i<Math.min(profiles.size(),(page+1)*rows);i++) {
            var saved=profiles.get(i);
            String map=saved.selection()==null ? Component.translatable("hosting.veiled.profiles.map_unavailable").getString()
                : (saved.mapName()==null ? saved.selection().mapId() : saved.mapName())+" · "+saved.release();
            addRenderableWidget(Button.builder(Component.literal(saved.profile().displayName()+" · "+map),b -> {
                selected=saved.profile().id(); rebuildWidgets();
            }).bounds(x,28+(i-page*rows)*24,w,20).build());
        }
        var current=profiles.stream().filter(p -> p.profile().id().equals(selected)).findFirst().orElse(null);
        name=new EditBox(font,x,height-76,Math.max(1,w-100),20,Component.translatable("hosting.veiled.profiles.name"));
        name.setMaxLength(128); if(current!=null) name.setValue(current.profile().displayName());
        name.active=current!=null && !loading; addRenderableWidget(name);
        addRenderableWidget(Button.builder(Component.translatable("hosting.veiled.profiles.rename"), b -> {
            var id=selected; var value=name.getValue(); var repository=repository();
            if (id==null || value.isBlank()) return;
            loading=true;
            PrivateHosting.content().supply(() -> repository.rename(id,value)).whenComplete((renamed,failure) -> minecraft.execute(() -> {
                loading=false;
                if(failure!=null) status="hosting.veiled.profiles.rename_failed";
                else profiles=profiles.stream().map(p -> p.profile().id().equals(id) ? new Saved(renamed,p.release(),p.selection(),p.mapName()) : p).toList();
                if (minecraft.gui.screen() == this) rebuildWidgets();
            }));
        }).bounds(x+w-96,height-76,96,20).build()).active=current!=null && !loading;
        addRenderableWidget(Button.builder(Component.translatable("hosting.veiled.resume_room"), b -> {
            if(current!=null && current.selection()!=null) PrivateHosting.startHost(new HostLaunchRequest(current.profile().id(),HostLaunchRequest.LaunchMode.RESUME_PROFILE,null,
                HostLaunchRequest.OverridePolicy.PRESERVE),sharing,admission,this);
        }).bounds(x,height-52,w,20).build()).active=current!=null && current.selection()!=null && !loading;
        addRenderableWidget(Button.builder(Component.literal("<"),b -> {page--;rebuildWidgets();}).bounds(x,height-28,40,20).build()).active=page>0;
        addRenderableWidget(Button.builder(Component.translatable("gui.back"),b -> onClose()).bounds(x+44,height-28,w-88,20).build());
        addRenderableWidget(Button.builder(Component.literal(">"),b -> {page++;rebuildWidgets();}).bounds(x+w-40,height-28,40,20).build()).active=(page+1)*rows<profiles.size();
    }
    @Override public void tick(){var host=PrivateHosting.host();if(host!=null && host.error()!=null)status=host.error();}
    @Override public void extractRenderState(GuiGraphicsExtractor g,int x,int y,float delta){
        super.extractRenderState(g,x,y,delta);g.centeredText(font,title,width/2,8,0xFFFFFFFF);
        if(!status.isEmpty()) g.centeredText(font,Component.translatable(status),width/2,height-90,0xFFFFFFFF);
    }
    @Override public void onClose(){var host=PrivateHosting.host();if(host!=null && host.state()!=HostController.State.RUNNING)host.close();minecraft.gui.setScreen(parent);}
}
