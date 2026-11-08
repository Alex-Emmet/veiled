package net.methanium.veiled.client.hosting;

import net.methanium.veiled.client.ClientRoomState;
import net.methanium.veiled.hosting.catalogue.PackageWorkPhase;
import net.methanium.veiled.network.payload.setup.HostedMapProgressPayload;
import net.minecraft.network.chat.Component;

public final class ClientHostedMapProgress {
    private static HostedMapProgressPayload view;
    private ClientHostedMapProgress(){}
    public static HostedMapProgressPayload view(){return view;}
    public static void receive(HostedMapProgressPayload incoming){
        var room=ClientRoomState.view();if(room==null || !room.roomEpoch().equals(incoming.epoch()))return;
        if(view==null || !view.epoch().equals(incoming.epoch()) || view.revision()<incoming.revision())view=incoming;
    }
    public static boolean active(){return view!=null && view.phase()!=PackageWorkPhase.IDLE && view.phase()!=PackageWorkPhase.COMPLETED && view.phase()!=PackageWorkPhase.FAILED && view.phase()!=PackageWorkPhase.CANCELLED;}
    public static Component label(){
        if(view==null)return Component.empty();
        var text=Component.translatable("hosting.veiled.selection_phase."+view.phase().name().toLowerCase(java.util.Locale.ROOT));
        if(!view.displayName().isEmpty())text.append(" · "+view.displayName());
        if(view.phase()==PackageWorkPhase.DOWNLOADING && view.expected()>0)text.append(" · "+view.received()/1024+" / "+view.expected()/1024+" KiB");
        return text;
    }
    public static void cancel(){if(view!=null && view.cancellable())net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new HostedMapProgressPayload.Cancel(view.epoch(),view.operation()));}
    public static void clear(){view=null;}
}
