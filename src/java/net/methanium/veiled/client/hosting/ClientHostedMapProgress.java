package net.methanium.veiled.client.hosting;

import net.methanium.veiled.client.session.*;
import net.methanium.veiled.client.setup.*;

import net.methanium.veiled.client.setup.ClientRoomState;
import net.methanium.veiled.hosting.catalogue.archive.PackageWorkPhase;
import net.methanium.veiled.network.payload.setup.map.HostedMapProgressPayload;
import net.minecraft.network.chat.Component;
import net.methanium.veiled.client.diagnostics.ClientDiagnostics;
import net.methanium.veiled.client.diagnostics.WorkOutcome;
import net.methanium.veiled.debug.client.DiagnosticFailurePoint;
import net.methanium.veiled.debug.client.DiagnosticStage;

public final class ClientHostedMapProgress {
    private static HostedMapProgressPayload view;
    private static net.methanium.veiled.client.session.ClientRoomSession.Token owner;
    private static net.minecraft.network.Connection source;
    private static net.methanium.veiled.client.diagnostics.ClientDiagnostics.WorkToken permission,phaseWork;
    private ClientHostedMapProgress(){}
    public static HostedMapProgressPayload view(){reconcile();return view;}
    public static void reconcile(){
        var room=ClientRoomState.view();
        if(view!=null && (room==null || !room.roomEpoch().equals(view.epoch()) || !room.capabilities().editSetup()
                || !net.methanium.veiled.client.session.ClientRoomSession.owns(owner,source)))clear();
    }
    public static void receive(HostedMapProgressPayload incoming){
        reconcile();
        var client=net.minecraft.client.Minecraft.getInstance();
        if(client.player==null)return;
        var incomingSource=client.player.connection.getConnection();
        var incomingOwner=net.methanium.veiled.client.session.ClientRoomSession.token(incomingSource);
        if(!net.methanium.veiled.client.session.ClientRoomSession.owns(incomingOwner,incomingSource))return;
        var room=ClientRoomState.view();if(room==null || !room.capabilities().editSetup() || !room.roomEpoch().equals(incoming.epoch()))return;
        if(view!=null && view.epoch().equals(incoming.epoch()) && view.revision()>=incoming.revision())return;
        if(view==null || view.phase()!=incoming.phase() || !java.util.Objects.equals(view.operation(),incoming.operation())) {
            boolean replaced=view!=null && !java.util.Objects.equals(view.operation(),incoming.operation());
            var outcome=replaced?WorkOutcome.CANCELLED:switch(incoming.phase()) {
                case FAILED -> WorkOutcome.FAILED;
                case CANCELLED, IDLE -> WorkOutcome.CANCELLED;
                default -> WorkOutcome.COMPLETED;
            };
            finishPhase(outcome);
            if(replaced)finishRoot(WorkOutcome.CANCELLED);
            if(permission==null && incoming.operation()!=null)
                permission=ClientDiagnostics.beginOperation(incoming.operation());
            if(stage(incoming.phase())!=null)phaseWork=ClientDiagnostics.beginWork(permission);
            if(incoming.phase()==PackageWorkPhase.COMPLETED || incoming.phase()==PackageWorkPhase.FAILED
                    || incoming.phase()==PackageWorkPhase.CANCELLED || incoming.phase()==PackageWorkPhase.IDLE)finishRoot(outcome);
        }
        view=incoming; owner=incomingOwner; source=incomingSource;
    }
    public static boolean active(){reconcile();return view!=null && view.phase()!=PackageWorkPhase.IDLE && view.phase()!=PackageWorkPhase.COMPLETED && view.phase()!=PackageWorkPhase.FAILED && view.phase()!=PackageWorkPhase.CANCELLED;}
    public static Component label(){
        if(view==null)return Component.empty();
        var text=Component.translatable("hosting.veiled.selection_phase."+view.phase().name().toLowerCase(java.util.Locale.ROOT));
        if(!view.displayName().isEmpty())text.append(" · "+view.displayName());
        if(view.phase()==PackageWorkPhase.DOWNLOADING && view.expected()>0)text.append(" · "+view.received()/1024+" / "+view.expected()/1024+" KiB");
        return text;
    }
    public static void cancel(){reconcile();if(view!=null && view.operation()!=null && view.cancellable())net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new HostedMapProgressPayload.Cancel(view.epoch(),view.operation()));}
    private static net.methanium.veiled.debug.client.DiagnosticStage stage(PackageWorkPhase phase) {
        return switch(phase) {
            case AUTHENTICATING -> net.methanium.veiled.debug.client.DiagnosticStage.CLIENT_MAP_AUTHENTICATION_WAIT;
            case DOWNLOADING -> net.methanium.veiled.debug.client.DiagnosticStage.CLIENT_MAP_DOWNLOAD_WAIT;
            case VERIFYING_ARCHIVE -> net.methanium.veiled.debug.client.DiagnosticStage.CLIENT_MAP_ARCHIVE_VERIFICATION_WAIT;
            case EXTRACTING -> net.methanium.veiled.debug.client.DiagnosticStage.CLIENT_MAP_EXTRACTION_WAIT;
            case VALIDATING_CONTENT -> net.methanium.veiled.debug.client.DiagnosticStage.CLIENT_MAP_VALIDATION_WAIT;
            case PROMOTING_CACHE -> net.methanium.veiled.debug.client.DiagnosticStage.CLIENT_MAP_PROMOTION_WAIT;
            case COMMITTING -> net.methanium.veiled.debug.client.DiagnosticStage.CLIENT_MAP_COMMIT_WAIT;
            default -> null;
        };
    }
    private static void finishPhase(WorkOutcome outcome) {
        if(view!=null && stage(view.phase())!=null)ClientDiagnostics.completeWork(stage(view.phase()),phaseWork,
            view.phase()==PackageWorkPhase.DOWNLOADING?view.received():1,outcome,DiagnosticFailurePoint.HOSTED_MAP_OPERATION,null);
        phaseWork=null;
    }
    private static void finishRoot(WorkOutcome outcome) {
        ClientDiagnostics.completeWork(DiagnosticStage.HOSTED_MAP_OPERATION,permission,1,outcome,
            DiagnosticFailurePoint.HOSTED_MAP_OPERATION,null);
        permission=null;
    }
    public static void clear(){finishPhase(WorkOutcome.CANCELLED);finishRoot(WorkOutcome.CANCELLED);view=null;owner=null;source=null;}
}
