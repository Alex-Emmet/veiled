package net.methanium.veiled.map.authoring;

import net.methanium.veiled.server.runtime.*;

import net.methanium.veiled.map.persistence.PanoramaStore;
import net.methanium.veiled.map.runtime.EditorRuntimeRegistry;

import java.util.UUID;

import net.minecraft.server.level.ServerPlayer;
import net.methanium.veiled.server.runtime.VeiledOperationException;

final class MapEditorPanoramaCommands {
    private final MapEditorService owner;
    private final EditorRuntimeRegistry editorWorlds;
    MapEditorPanoramaCommands(MapEditorService owner) {
        this.owner = owner;
        this.editorWorlds = owner.editorWorlds;
    }
    boolean ownsPanoramaRevision(UUID actor,UUID session,long revision) {
        var current=owner.sessionFor(actor);
        return current!=null && current.sessionId().equals(session) && current.document().draftRevision()==revision;
    }
    MapEditorService.PanoramaContext panoramaContext(ServerPlayer actor, UUID attachment, long revision) {
        var current = owner.session(actor);
        current.workspace().requireEditable(); editorWorlds.requireCurrent(actor);
        if (!current.sessionId().equals(attachment) || current.document().draftRevision() != revision)
            throw VeiledOperationException.translated("error.veiled.map.panorama.stale");
        return new MapEditorService.PanoramaContext(attachment,current.workspace().id(),revision,editorWorlds.worldRevision(current.workspace().runtime()));
    }
    void attachPanorama(ServerPlayer actor, MapEditorService.PanoramaContext captured, PanoramaStore.VerifiedPanorama media, float yaw) {
        var now = panoramaContext(actor,captured.session(),captured.draftRevision());
        if (!now.equals(captured)) throw VeiledOperationException.translated("error.veiled.map.panorama.stale");
        owner.mutate(actor, draft -> draft.setPanorama(new net.methanium.veiled.hosting.catalogue.release.MapPanoramaRef(media.contentDigest(),yaw)));
    }
    net.methanium.veiled.hosting.catalogue.release.MapPanoramaRef panorama(UUID actor) {
        var current = owner.sessionFor(actor); return current == null ? null : current.document().draft().panorama();
    }
    void editPanorama(ServerPlayer actor, UUID attachment, long revision, boolean remove, float yaw) {
        panoramaContext(actor,attachment,revision);
        owner.mutate(actor, draft -> {
            var previous = draft.panorama();
            if (remove) draft.setPanorama(null);
            else if (previous != null) draft.setPanorama(new net.methanium.veiled.hosting.catalogue.release.MapPanoramaRef(previous.contentDigest(),yaw));
        });
    }
}
