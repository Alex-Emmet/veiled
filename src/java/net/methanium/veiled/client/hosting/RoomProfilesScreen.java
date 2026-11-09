package net.methanium.veiled.client.hosting;

import java.util.*;
import net.methanium.veiled.hosting.HostLaunchRequest;
import net.methanium.veiled.hosting.protocol.*;
import net.methanium.veiled.server.hosting.*;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

final class RoomProfilesScreen extends Screen {
    private record Saved(RoomProfileRepository.Profile profile, String release) {}
    private final Screen parent;
    private final SharingMode sharing;
    private final AdmissionPolicy admission;
    private List<Saved> profiles=List.of();
    private boolean requested;
    private String status="";
    private int page;
    RoomProfilesScreen(Screen parent,SharingMode sharing,AdmissionPolicy admission){
        super(Component.translatable("hosting.veiled.resume_room"));this.parent=parent;this.sharing=sharing;this.admission=admission;
    }
    @Override protected void init(){
        if(!requested){
            requested=true;
            var owner=minecraft.getUser().getProfileId();
            PrivateHosting.content().supply(() -> {
                var repository=new RoomProfileRepository(PrivateHosting.storageRoot().resolve("profiles").resolve(owner.toString()));
                var result=new ArrayList<Saved>();
                for(var profile:repository.list()){
                    var store=new HostedRoomStateStore(repository.path(profile).resolve("room.json"));
                    if(!store.exists())continue;
                    var state=store.load();result.add(new Saved(profile,state.releaseId()==null?"No map":state.releaseId()));
                }
                return List.copyOf(result);
            }).whenComplete((saved,failure) -> minecraft.execute(() -> {
                if(minecraft.gui.screen()!=this)return;
                if(failure==null)profiles=saved;else status="Saved rooms could not be read. No profiles were changed.";
                rebuildWidgets();
            }));
        }
        int rows=Math.max(1,(height-80)/24),w=Math.min(360,width-16),x=(width-w)/2;
        for(int i=page*rows;i<Math.min(profiles.size(),(page+1)*rows);i++){
            var saved=profiles.get(i);
            addRenderableWidget(Button.builder(Component.literal(saved.profile().displayName()+" · "+saved.release()),b -> {
                PrivateHosting.startHost(new HostLaunchRequest(saved.profile().id(),HostLaunchRequest.LaunchMode.RESUME_PROFILE,null,
                    HostLaunchRequest.OverridePolicy.PRESERVE),sharing,admission,this);
            }).bounds(x,28+(i-page*rows)*24,w,20).build());
        }
        addRenderableWidget(Button.builder(Component.literal("<"),b -> {page--;rebuildWidgets();}).bounds(x,height-28,40,20).build()).active=page>0;
        addRenderableWidget(Button.builder(Component.translatable("gui.back"),b -> onClose()).bounds(x+44,height-28,w-88,20).build());
        addRenderableWidget(Button.builder(Component.literal(">"),b -> {page++;rebuildWidgets();}).bounds(x+w-40,height-28,40,20).build()).active=(page+1)*rows<profiles.size();
    }
    @Override public void tick(){var host=PrivateHosting.host();if(host!=null && host.error()!=null)status=Component.translatable(host.error()).getString();}
    @Override public void extractRenderState(GuiGraphicsExtractor g,int x,int y,float delta){
        super.extractRenderState(g,x,y,delta);g.centeredText(font,title,width/2,8,0xFFFFFFFF);
        g.centeredText(font,Component.literal(status),width/2,height-44,0xFFFFFFFF);
    }
    @Override public void onClose(){var host=PrivateHosting.host();if(host!=null && host.state()!=HostController.State.RUNNING)host.close();minecraft.gui.setScreen(parent);}
}
