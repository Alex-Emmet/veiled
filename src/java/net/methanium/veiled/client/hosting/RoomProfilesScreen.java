package net.methanium.veiled.client.hosting;

import net.methanium.veiled.hosting.protocol.admission.AdmissionPolicy;
import net.methanium.veiled.hosting.protocol.session.SharingMode;

import java.util.*;
import net.methanium.veiled.hosting.HostLaunchRequest;
import net.methanium.veiled.hosting.catalogue.release.InstalledMapSelection;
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
    private SharingMode sharing;
    private AdmissionPolicy admission;
    private final Map<UUID, String> renameDrafts = new HashMap<>();
    private boolean allowOfflineAccounts;
    private List<Saved> profiles = List.of();
    private UUID selected;
    private boolean requested, loading = true;
    private String status = "hosting.veiled.profiles.loading";
    private int page;
    private EditBox name;
    private long generation;
    RoomProfilesScreen(Screen parent, SharingMode sharing, AdmissionPolicy admission) {
        this(parent, sharing, admission, false);
    }
    RoomProfilesScreen(Screen parent, SharingMode sharing, AdmissionPolicy admission, boolean allowOfflineAccounts) {
        super(Component.translatable("hosting.veiled.resume_room")); this.parent=parent; this.sharing=sharing; this.admission=admission;
        this.allowOfflineAccounts = allowOfflineAccounts;
    }
    private RoomProfileRepository repository() {
        return new RoomProfileRepository(PrivateHosting.storageRoot().resolve("profiles").resolve(minecraft.getUser().getProfileId().toString()));
    }
    @Override protected void init() {
        if (!requested) {
            requested=true;
            var repository=repository();
            long owner = generation;
            UUID account = minecraft.getUser().getProfileId();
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
                if (owner != generation || !account.equals(minecraft.getUser().getProfileId())) return;
                loading=false;
                if (failure != null) status="hosting.veiled.profiles.failed";
                else {
                    profiles=loaded.profiles();
                    status=loaded.partial() ? "hosting.veiled.profiles.partial" : profiles.isEmpty() ? "hosting.veiled.profiles.empty" : "";
                }
                if (minecraft.gui.screen() == this) rebuildWidgets();
            }));
        }
        int rows=Math.max(1,(height-158)/24), w=Math.min(360,width-16), x=(width-w)/2;
        for(int i=page*rows;i<Math.min(profiles.size(),(page+1)*rows);i++) {
            var saved=profiles.get(i);
            String map=saved.selection()==null ? Component.translatable("hosting.veiled.profiles.map_unavailable").getString()
                : (saved.mapName()==null ? saved.selection().mapId() : saved.mapName())+" · "+saved.release();
            addRenderableWidget(Button.builder(Component.literal(saved.profile().displayName()+" · "+map),b -> {
                selected=saved.profile().id(); rebuildWidgets();
            }).bounds(x,28+(i-page*rows)*24,w,20).build());
        }
        var current=profiles.stream().filter(p -> p.profile().id().equals(selected)).findFirst().orElse(null);
        name=new EditBox(font,x,height-124,Math.max(1,w-100),20,Component.translatable("hosting.veiled.profiles.name"));
        name.setMaxLength(128); if(current!=null) name.setValue(renameDrafts.getOrDefault(current.profile().id(), current.profile().displayName()));
        name.setResponder(value -> { if (selected != null) renameDrafts.put(selected, value); });
        name.active=current!=null && !loading; addRenderableWidget(name);
        addRenderableWidget(Button.builder(Component.translatable("hosting.veiled.profiles.rename"), b -> {
            var id=selected; var value=name.getValue(); var repository=repository();
            if (id==null || value.isBlank()) return;
            loading=true;
            long owner = generation;
            UUID account = minecraft.getUser().getProfileId();
            PrivateHosting.content().supply(() -> repository.rename(id,value)).whenComplete((renamed,failure) -> minecraft.execute(() -> {
                if (owner != generation || !account.equals(minecraft.getUser().getProfileId())) return;
                loading=false;
                if(failure!=null) status="hosting.veiled.profiles.rename_failed";
                else { renameDrafts.remove(id); profiles=profiles.stream().map(p -> p.profile().id().equals(id) ? new Saved(renamed,p.release(),p.selection(),p.mapName()) : p).toList(); }
                if (minecraft.gui.screen() == this) rebuildWidgets();
            }));
        }).bounds(x+w-96,height-124,96,20).build()).active=current!=null && !loading;
        int optionWidth = (w - 8) / 3;
        addRenderableWidget(HostLaunchOptions.sharing(() -> sharing, value -> { sharing = value; rebuildWidgets(); },
            new net.methanium.veiled.client.screen.widgets.UiRect(x, height - 100, x + optionWidth, height - 80))).active = !loading;
        addRenderableWidget(HostLaunchOptions.admission(() -> admission, value -> { admission = value; rebuildWidgets(); },
            new net.methanium.veiled.client.screen.widgets.UiRect(x + optionWidth + 4, height - 100, x + 2 * optionWidth + 4, height - 80))).active = !loading;
        var offline = addRenderableWidget(Button.builder(net.minecraft.network.chat.CommonComponents.optionStatus(
            Component.translatable("hosting.veiled.allow_offline_accounts"), allowOfflineAccounts), b -> {
                allowOfflineAccounts = !allowOfflineAccounts; rebuildWidgets();
            }).bounds(x + 2 * (optionWidth + 4),height-100,optionWidth,20).build());
        offline.active = !loading;
        offline.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.translatable("hosting.veiled.allow_offline_accounts.description")));
        addRenderableWidget(Button.builder(Component.translatable("hosting.veiled.resume_room"), b -> {
            if(current!=null && current.selection()!=null && !loading && !PrivateHosting.busy()
                    && (sharing == SharingMode.LAN_ONLY || PrivateHosting.configuration().relayConfigured())) PrivateHosting.startHost(new HostLaunchRequest(current.profile().id(),HostLaunchRequest.LaunchMode.RESUME_PROFILE,null,
                HostLaunchRequest.OverridePolicy.PRESERVE,allowOfflineAccounts),sharing,admission,this);
        }).bounds(x,height-52,w,20).build()).active=current!=null && current.selection()!=null && !loading && !PrivateHosting.busy()
            && (sharing == SharingMode.LAN_ONLY || PrivateHosting.configuration().relayConfigured());
        addRenderableWidget(Button.builder(Component.literal("<"),b -> {page--;rebuildWidgets();}).bounds(x,height-28,40,20).build()).active=page>0;
        addRenderableWidget(Button.builder(Component.translatable("gui.back"),b -> onClose()).bounds(x+44,height-28,w-88,20).build());
        addRenderableWidget(Button.builder(Component.literal(">"),b -> {page++;rebuildWidgets();}).bounds(x+w-40,height-28,40,20).build()).active=(page+1)*rows<profiles.size();
    }
    @Override public void tick(){var host=PrivateHosting.host();if(host!=null && host.error()!=null)status=host.error();}
    @Override public void extractRenderState(GuiGraphicsExtractor g,int x,int y,float delta){
        super.extractRenderState(g,x,y,delta);g.centeredText(font,title,width/2,8,0xFFFFFFFF);
        if (!PrivateHosting.configuration().relayConfigured() && sharing != SharingMode.LAN_ONLY)
            g.centeredText(font, Component.translatable("hosting.veiled.resume.relay_unconfigured"), width / 2, height - 76, 0xFFFFFFFF);
        else if(!status.isEmpty()) g.centeredText(font,Component.translatable(status),width/2,height-76,0xFFFFFFFF);
        else {
            var current = profiles.stream().filter(profile -> profile.profile().id().equals(selected)).findFirst().orElse(null);
            if (current != null) {
                String map = current.selection() == null ? Component.translatable("hosting.veiled.profiles.map_unavailable").getString()
                    : (current.mapName() == null ? current.selection().mapId() : current.mapName()) + " · " + current.release();
                g.centeredText(font, Component.translatable("hosting.veiled.resume.pinned_map", map), width / 2, height - 76, 0xFFFFFFFF);
            }
        }
    }
    @Override public void onClose(){generation++; var host=PrivateHosting.host();if(host!=null && host.state()!=HostController.State.RUNNING)host.close();minecraft.gui.setScreen(parent);}
}
