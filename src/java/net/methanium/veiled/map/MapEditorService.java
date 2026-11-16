package net.methanium.veiled.map;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;
import net.methanium.veiled.map.cartography.*;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.methanium.veiled.config.GameConfig;
import net.methanium.veiled.config.GameConfigValidator;
import net.methanium.veiled.map.validation.IssueSeverity;
import net.methanium.veiled.map.validation.ValidationReport;
import net.methanium.veiled.server.VeiledOperationException;

public final class MapEditorService {
    public record PanoramaContext(UUID session, UUID workspace, long draftRevision, long worldRevision) {}
    public synchronized boolean ownsPanoramaRevision(UUID actor,UUID session,long revision) {
        var current=sessions.get(actor);
        return current!=null && current.sessionId().equals(session) && current.document().draftRevision()==revision;
    }
    public synchronized PanoramaContext panoramaContext(ServerPlayer actor, UUID attachment, long revision) {
        var current = session(actor);
        current.workspace().requireEditable(); editorWorlds.requireCurrent(actor);
        if (!current.sessionId().equals(attachment) || current.document().draftRevision() != revision)
            throw VeiledOperationException.translated("error.veiled.map.panorama.stale");
        return new PanoramaContext(attachment,current.workspace().id(),revision,editorWorlds.worldRevision(current.workspace().runtime()));
    }
    public synchronized void attachPanorama(ServerPlayer actor, PanoramaContext captured, PanoramaStore.VerifiedPanorama media, float yaw) {
        var now = panoramaContext(actor,captured.session(),captured.draftRevision());
        if (!now.equals(captured)) throw VeiledOperationException.translated("error.veiled.map.panorama.stale");
        mutate(actor, draft -> draft.setPanorama(new net.methanium.veiled.hosting.catalogue.MapPanoramaRef(media.contentDigest(),yaw)));
    }
    public synchronized net.methanium.veiled.hosting.catalogue.MapPanoramaRef panorama(UUID actor) {
        var current = sessions.get(actor); return current == null ? null : current.document().draft().panorama();
    }
    public synchronized void editPanorama(ServerPlayer actor, UUID attachment, long revision, boolean remove, float yaw) {
        panoramaContext(actor,attachment,revision);
        mutate(actor, draft -> {
            var previous = draft.panorama();
            if (remove) draft.setPanorama(null);
            else if (previous != null) draft.setPanorama(new net.methanium.veiled.hosting.catalogue.MapPanoramaRef(previous.contentDigest(),yaw));
        });
    }
    private final Map<UUID, MapEditorSession> sessions = new HashMap<>();
    private final Map<String, MapEditorWorkspace> workspaces = new HashMap<>();
    private final Map<UUID, net.methanium.veiled.map.validation.ValidationReport> publishedValidation = new HashMap<>();
    private final Map<UUID, Long> publishedWorldRevisions = new HashMap<>();
    private record CachedValidation(long draftRevision, long worldRevision, RuntimeMap runtime, long checkedTick,
            MapDefinition definition, List<net.methanium.veiled.map.validation.ValidationIssue> compilationIssues,
            ValidationReport report) {}
    private final Map<UUID, CachedValidation> validationCache = new HashMap<>();
    private final MapRepository maps;
    private final EditorRuntimeRegistry editorWorlds;
    private final MapEditorListener listener;
    private final WorldBrushController worldBrush = new WorldBrushController();
    private final CartographyTerrainPainter terrainPainter = new CartographyTerrainPainter(new CartographyBlockColorSampler());

    public MapEditorService(MapRepository maps, EditorRuntimeRegistry editorWorlds) {
        this(maps, editorWorlds, MapEditorListener.NO_OP);
    }

    public MapEditorService(MapRepository maps, EditorRuntimeRegistry editorWorlds,
            MapEditorListener listener) {
        this.maps = maps;
        this.editorWorlds = editorWorlds;
        this.listener = listener;
    }

    public synchronized void requireCanCreate(ServerPlayer admin, String id) {
        requireValidId(id);
        if (sessions.containsKey(admin.getUUID())) throw VeiledOperationException.translated("error.veiled.map.already_editing");
        if (maps.hasKnownId(id)) {
            throw VeiledOperationException.translated("error.veiled.map.duplicate_id", id);
        }
        if (workspaces.containsKey(id)) throw VeiledOperationException.translated("error.veiled.map.duplicate_id", id);
    }

    public synchronized void requireCanEdit(ServerPlayer admin, String id) {
        requireValidId(id);
        if (sessions.containsKey(admin.getUUID())) throw VeiledOperationException.translated("error.veiled.map.already_editing");
        if (maps.getEditable(id) == null && !workspaces.containsKey(id)) throw VeiledOperationException.translated("error.veiled.map.unknown_id", id);
        if (workspaces.containsKey(id) && workspaces.get(id).state() != MapEditorWorkspace.State.LOADING)
            workspaces.get(id).requireEditable();
    }

    public synchronized MapDraft editing(UUID administrator) {
        MapEditorSession session = sessions.get(administrator);
        return session == null ? null : session.document().draft();
    }

    public synchronized boolean hasActiveSession(UUID administrator) {
        return sessions.containsKey(administrator);
    }

    public synchronized MapDraft createMap(ServerPlayer admin, String id, double radius) {
        return createMap(admin, id, id, radius);
    }

    public synchronized MapDraft createMap(ServerPlayer admin, String id, String templateId, double radius) {
        return createMap(admin, id, templateId,
            new CircularPlayArea(admin.getX(), admin.getZ(), radius), null);
    }

    public synchronized MapDraft createMap(ServerPlayer admin, String id, String templateId,
            PlayArea playArea, PositionRegion daySpawn) {
        requireCanCreate(admin, id);
        return createMap(admin, new MapDraft(id, id, templateId, playArea, daySpawn));
    }

    public synchronized MapDraft createMap(ServerPlayer admin, MapDraft draft) {
        requireCanCreate(admin, draft.id());
        attach(admin, newWorkspace(draft, 0L, false, editorWorlds.require(admin.getUUID())));
        notifyOpened(admin.getUUID(), status(admin.getUUID()));
        return draft;
    }

    public synchronized MapDraft createMap(ServerPlayer admin, String id, String templateId,
            PlayArea playArea, VerticalPlayBounds bounds, PositionRegion spawn) {
        MapDraft draft = new MapDraft(id, id, templateId, playArea, spawn);
        draft.setVerticalBounds(bounds);
        return createMap(admin, draft);
    }

    public synchronized MapDraft editMap(ServerPlayer admin, String id) {
        requireCanEdit(admin, id);
        MapEditorWorkspace existing = workspaces.get(id);
        if (existing != null) {
            if (existing.state() == MapEditorWorkspace.State.LOADING) {
                var runtime = editorWorlds.require(admin.getUUID());
                existing.document().initializeNormalized(draft -> {
                    draft.setVerticalBounds(draft.verticalBounds()
                        .clampedTo(runtime.level().getMinY(), runtime.level().getMaxY()));
                    return draft;
                });
                existing.ready(runtime);
            }
            attach(admin, existing);
            notifyOpened(admin.getUUID(), status(admin.getUUID()));
            publishChanged(admin.getUUID());
            return existing.document().draft();
        }
        MapDefinition map = maps.getEditable(id);
        MapDraft draft = MapDraft.from(map);
        var level = editorWorlds.require(admin.getUUID()).level();
        draft.setVerticalBounds(draft.verticalBounds().clampedTo(level.getMinY(), level.getMaxY()));
        attach(admin, newWorkspace(draft, map.revision(), true, editorWorlds.require(admin.getUUID())));
        notifyOpened(admin.getUUID(), status(admin.getUUID()));
        return draft;
    }

    public synchronized void cancel(ServerPlayer admin) {
        var workspace = workspaceFor(admin.getUUID());
        if (workspace != null && workspace.state() == MapEditorWorkspace.State.SAVING) workspace.requireEditable();
        cartographyCorners.remove(admin.getUUID());
        MapEditorSession session = sessions.remove(admin.getUUID());
        if (session != null) {
            detach(session);
            notifyClosed(admin.getUUID(), session.sessionId());
        }
    }

    public synchronized MapDefinition prepareSave(ServerPlayer admin) {
        MapDefinition map = prepareDraftSave(admin);
        validationCache.remove(admin.getUUID());
        var report = validation(map, admin.getUUID());
        if (!report.valid()) {
            throw VeiledOperationException.validation("error.veiled.map.publish_blocked", report.issues());
        }
        return map;
    }

    public synchronized MapDefinition prepareDraftSave(ServerPlayer admin) {
        MapEditorSession session = session(admin);
        session.workspace().requireEditable();
        worldBrush.suspend(admin);
        MapEditorDocument document = session.document();
        MapDraft draft = document.draft();
        MapDefinition current = maps.getEditable(draft.id());
        if (document.persisted() && (current == null || current.revision() != document.baseMapRevision())) {
            throw VeiledOperationException.translated("error.veiled.map.changed_since_edit_start");
        }
        MapDefinition map = draft.build(document.persisted() ? document.baseMapRevision() + 1L : 1L);
        if (maps.templateUsedByOtherMap(map.worldTemplateId(), map.id())) {
            throw VeiledOperationException.translated("error.veiled.map.template_shared");
        }
        return map;
    }

    public synchronized void commitSave(ServerPlayer admin, MapDefinition map) {
        MapEditorSession session = sessions.get(admin.getUUID());
        if (session == null || !session.document().draft().id().equals(map.id())) {
            throw new IllegalStateException("Definition does not belong to editor session");
        }
        commitCheckpoint(admin, map);
        cancel(admin);
    }

    public synchronized void commitCheckpoint(ServerPlayer admin, MapDefinition map) {
        commitCheckpoint(admin, map, false);
    }

    public synchronized void commitCheckpoint(ServerPlayer admin, MapDefinition map, boolean draft) {
        MapEditorSession session = session(admin);
        commitCheckpoint(session.workspace().id(), map, draft);
    }

    public synchronized void commitCheckpoint(UUID workspaceId, MapDefinition map, boolean draft) {
        MapEditorWorkspace workspace = workspace(workspaceId);
        if (!workspace.mapId().equals(map.id())) {
            throw new IllegalStateException("Definition does not belong to editor session");
        }
        if (draft) maps.saveDraft(map);
        else maps.save(map);
        workspace.markSaved(map.revision(), editorWorlds.worldRevision(workspace.runtime()));
        publishWorkspaceChanged(workspace);
    }

    public synchronized void acknowledgeCheckpoint(UUID workspaceId, MapRepository.PersistedDefinition receipt) {
        maps.installPersisted(receipt);
        MapEditorWorkspace workspace = workspace(workspaceId);
        if (!workspace.mapId().equals(receipt.definition().id())) throw new IllegalStateException("Checkpoint owner changed");
        workspace.markSaved(receipt.definition().revision(), editorWorlds.worldRevision(workspace.runtime()));
        publishWorkspaceChanged(workspace);
    }

    public synchronized void save(ServerPlayer admin) {
        commitSave(admin, prepareSave(admin));
    }

    public synchronized boolean hasActiveSessions() { return !workspaces.isEmpty(); }

    public synchronized boolean hasActiveSessionFor(String mapId) { return workspaces.containsKey(mapId); }

    public synchronized void undo(ServerPlayer admin) {
        session(admin).workspace().requireEditable();
        if (!session(admin).document().undo()) throw VeiledOperationException.translated("error.veiled.map.nothing_to_undo");
        publishChanged(admin.getUUID());
    }

    public synchronized void redo(ServerPlayer admin) {
        session(admin).workspace().requireEditable();
        if (!session(admin).document().redo()) throw VeiledOperationException.translated("error.veiled.map.nothing_to_redo");
        publishChanged(admin.getUUID());
    }

    public synchronized void undoCartography(ServerPlayer admin) {
        var current = session(admin);
        current.workspace().requireEditable();
        if (!current.document().undoCartography()) throw VeiledOperationException.translated("error.veiled.map.nothing_to_undo");
        publishChanged(admin.getUUID());
    }

    public synchronized void redoCartography(ServerPlayer admin) {
        var current = session(admin);
        current.workspace().requireEditable();
        if (!current.document().redoCartography()) throw VeiledOperationException.translated("error.veiled.map.nothing_to_redo");
        publishChanged(admin.getUUID());
    }

    public synchronized MapEditorStatus status(UUID administrator) {
        MapEditorSession session = sessions.get(administrator);
        if (session == null) return null;
        var document = session.document();
        MapDefinition definition = document.draft().build();
        return new MapEditorStatus(administrator, session.sessionId(), document.draftRevision(), document.viewRevision(),
            session.workspace().hasUnsavedChanges(editorWorlds.worldRevision(session.workspace().runtime())),
            document.canUndo(), document.canRedo(), definition, validation(definition, administrator, false),
            session.workspace().participants().stream().map(participant -> editorName(session.workspace(), participant.administrator())).toList(),
            session.workspace().state() == MapEditorWorkspace.State.SAVING, document.undoAuthor(), document.cartographyRevision(),
            document.canUndoCartography(), document.canRedoCartography());
    }

    private String editorName(MapEditorWorkspace workspace, UUID administrator) {
        var player = workspace.runtime().level().getServer().getPlayerList().getPlayer(administrator);
        return player == null ? administrator.toString() : player.getName().getString();
    }

    public synchronized void applyAction(ServerPlayer admin, UUID sessionId,
            long observedRevision, MapEditorAction action) {
        MapEditorSession current = session(admin);
        if (!current.sessionId().equals(sessionId)) {
            throw VeiledOperationException.translated("error.veiled.map.editor_session_inactive");
        }
        if (!(action instanceof MapEditorAction.Goto) && observedRevision != current.document().draftRevision()) {
            notifyChanged(admin.getUUID(), status(admin.getUUID()));
            throw VeiledOperationException.translated("error.veiled.map.editor_action_stale");
        }
        switch (action) {
            case MapEditorAction.PutLocation value -> mutate(admin, draft -> draft.putLocation(value.location()));
            case MapEditorAction.RemoveLocation value -> mutate(admin, draft -> draft.removeLocation(value.id()));
            case MapEditorAction.PutTriggerVolume value -> mutate(admin, draft -> draft.putTriggerVolume(value.volume()));
            case MapEditorAction.RemoveTriggerVolume value -> mutate(admin, draft -> draft.removeTriggerVolume(value.id()));
            case MapEditorAction.StartWorldBrush value -> {
                editorWorlds.requireCurrent(admin); current.workspace().requireEditable();
                worldBrush.start(admin, current, value);
            }
            case MapEditorAction.ControlWorldBrush value -> {
                editorWorlds.requireCurrent(admin); current.workspace().requireEditable();
                worldBrush.control(admin, current, value.command(), paint -> editPage(admin, paint.pageId(), page -> CartographyEdits.drawing(page,
                    new MapDrawing(page.drawing().pixels().paint(paint.spans(), page.width(), page.height()), page.drawing().elements()))));
            }
            case MapEditorAction.CreateMap ignored -> mutate(admin, draft -> {
                editorWorlds.requireCurrent(admin);
                if (draft.cartography() != null) throw CartographyValidator.invalid("settings");
                draft.setCartography(new CartographyDefinition("base", false, CartographyDefinition.PageFallback.BASE_PAGE,
                    List.of(new MapPage("base", Component.translatable("screen.veiled.map.base").getString(), 512, 512,
                        new MapProjection(admin.getX(), admin.getZ(), 256, 256, 1, 1), MapDrawing.empty(), List.of(), List.of()))));
            });
            case MapEditorAction.DisableMap ignored -> mutate(admin, draft -> draft.setCartography(null));
            case MapEditorAction.AddPage value -> editCartography(admin, book -> {
                var next = CartographyEdits.addPage(book, value.pageId(), value.displayName());
                return value.projection() == null ? next : CartographyEdits.replacePage(next, new MapPage(value.pageId(), value.displayName(), value.width(), value.height(),
                    value.projection(), MapDrawing.empty(), List.of(), List.of()));
            });
            case MapEditorAction.RemovePage value -> editCartography(admin, book -> CartographyEdits.removePage(book, value.pageId()));
            case MapEditorAction.RedirectRemovePage value -> editCartography(admin,
                book -> CartographyEdits.redirectAndRemovePage(book, value.pageId(), value.destinationPageId()));
            case MapEditorAction.MoveMapPage value -> editCartography(admin, book -> CartographyEdits.movePage(book, value.pageId(), value.index()));
            case MapEditorAction.DuplicateMapPage value -> editCartography(admin, book -> CartographyEdits.duplicatePage(book, value.sourcePageId(), value.pageId(), value.name()));
            case MapEditorAction.RenamePage value -> editPage(admin, value.pageId(), page -> CartographyEdits.rename(page, value.name()));
            case MapEditorAction.SetBasePage value -> editCartography(admin, book -> new CartographyDefinition(
                value.pageId(), book.automaticPageSelection(), book.fallback(), book.pages(), book.palette()));
            case MapEditorAction.SetMapSettings value -> editCartography(admin, book -> new CartographyDefinition(
                book.basePageId(), value.automaticSelection(), value.fallback(), book.pages(), book.palette()));
            case MapEditorAction.SetMapPalette value -> editCartography(admin, book -> new CartographyDefinition(
                book.basePageId(), book.automaticPageSelection(), book.fallback(), book.pages(), value.colors()));
            case MapEditorAction.SetPageProjection value -> editPage(admin, value.pageId(), page -> CartographyEdits.projection(page, value.projection()));
            case MapEditorAction.SetPageDimensions value -> editCartography(admin, book -> CartographyEdits.resize(book, value));
            case MapEditorAction.EditPageWindow value -> editCartography(admin, book -> CartographyEdits.editWindow(book, value));
            case MapEditorAction.AddMapElement value -> editPage(admin, value.pageId(), page -> CartographyEdits.editElement(page, value.element().id(), value.element(), false));
            case MapEditorAction.PaintMapPixels value -> editPage(admin, value.pageId(), page -> CartographyEdits.drawing(page,
                new MapDrawing(page.drawing().pixels().paint(value.spans(), page.width(), page.height()), page.drawing().elements())));
            case MapEditorAction.PaintMapTerrain value -> {
                editorWorlds.requireCurrent(admin);
                var level = (net.minecraft.server.level.ServerLevel) admin.level();
                editPage(admin, value.pageId(), page -> {
                    var spans = terrainPainter.paintSurface(level, page, value.coverage());
                    return CartographyEdits.drawing(page, new MapDrawing(
                        page.drawing().pixels().paint(spans, page.width(), page.height()), page.drawing().elements()));
                });
            }
            case MapEditorAction.ReplaceMapElement value -> editPage(admin, value.pageId(), page -> CartographyEdits.editElement(page, value.element().id(), value.element(), true));
            case MapEditorAction.RemoveMapElement value -> editPage(admin, value.pageId(), page -> CartographyEdits.editElement(page, value.elementId(), null, true));
            case MapEditorAction.AddMapHotspot value -> editPage(admin, value.pageId(), page -> CartographyEdits.editHotspot(page, value.hotspot().id(), value.hotspot(), false));
            case MapEditorAction.AddReciprocalMapHotspot value -> editCartography(admin, book -> {
                if (!(value.hotspot().action() instanceof MapHotspotAction.OpenPage actionLink)
                        || !(value.reverse().action() instanceof MapHotspotAction.OpenPage reverse)
                        || !value.pageId().equals(reverse.pageId())) throw CartographyValidator.invalid("action");
                var sourcePage = CartographyEdits.requirePage(book, value.pageId());
                var source = CartographyEdits.replacePage(book,
                    CartographyEdits.editHotspot(sourcePage, value.hotspot().id(), value.hotspot(), false));
                return CartographyEdits.replacePage(source, CartographyEdits.editHotspot(
                    CartographyEdits.requirePage(source, actionLink.pageId()), value.reverse().id(), value.reverse(), false));
            });
            case MapEditorAction.ReplaceMapHotspot value -> editPage(admin, value.pageId(), page -> CartographyEdits.editHotspot(page, value.hotspot().id(), value.hotspot(), true));
            case MapEditorAction.RemoveMapHotspot value -> editPage(admin, value.pageId(), page -> CartographyEdits.editHotspot(page, value.hotspotId(), null, true));
            case MapEditorAction.SetPageWorldRegions value -> {
                editorWorlds.requireCurrent(admin);
                editPage(admin, value.pageId(), page -> CartographyEdits.regions(page, value.regions()));
            }
            case MapEditorAction.CopyMapDrawing value -> editCartography(admin, book -> CartographyEdits.replacePage(book,
                CartographyEdits.drawing(CartographyEdits.requirePage(book, value.pageId()), new MapDrawing(
                    CartographyEdits.requirePage(book, value.sourcePageId()).drawing().pixels(),
                    CartographyEdits.requirePage(book, value.sourcePageId()).drawing().elements().stream().map(CartographyEdits::copy).toList()))));
            case MapEditorAction.CaptureMapCorner value -> captureMapCorner(admin, value);
            case MapEditorAction.Place value -> place(admin, value.target());
            case MapEditorAction.Clear value -> clearTarget(admin, value.target());
            case MapEditorAction.Goto value -> gotoMarker(admin, value.target());
            case MapEditorAction.Resize value -> resize(admin, value.target(), value.radius());
            case MapEditorAction.SetVerticalTolerance value -> setVerticalTolerance(admin, value.target(), value.tolerance());
            case MapEditorAction.Rotate value -> rotate(admin, value.target(), value.yaw(), value.pitch());
            case MapEditorAction.Undo ignored -> undo(admin);
            case MapEditorAction.Redo ignored -> redo(admin);
            case MapEditorAction.UndoCartography ignored -> undoCartography(admin);
            case MapEditorAction.RedoCartography ignored -> redoCartography(admin);
            case MapEditorAction.AddSlot ignored -> addSlot(admin);
            case MapEditorAction.InsertSlot value -> insertSlot(admin, value.index());
            case MapEditorAction.RemoveSlot value -> removeSlot(admin, value.index());
            case MapEditorAction.MoveSlot value -> moveSlot(admin, value.from(), value.to());
            case MapEditorAction.SwapSlots value -> swapSlots(admin, value.first(), value.second());
            case MapEditorAction.AddExecution value -> addExecutionPosition(admin, value.radius());
            case MapEditorAction.RemoveExecution value -> removeExecutionPosition(admin, value.index());
            case MapEditorAction.SetPlayAreaRadius value -> setMapRadius(admin, value.radius());
            case MapEditorAction.SetPlayArea value -> {
                editorWorlds.requireCurrent(admin);
                mutate(admin, draft -> draft.setPlayArea(java.util.Objects.requireNonNull(value.area())));
            }
            case MapEditorAction.SetPlayAreaCenter ignored -> setPlayAreaCenter(admin);
            case MapEditorAction.SetVerticalBounds value -> setVerticalBounds(admin, value.minY(), value.maxY());
            case MapEditorAction.SetDisplayName value -> setDisplayName(admin, value.name());
            case MapEditorAction.SetGameDefault value -> setGameDefault(admin, value.setting(), value.value());
            case MapEditorAction.Save ignored ->
                throw VeiledOperationException.translated("error.veiled.map.action_handled_elsewhere");
            case MapEditorAction.SaveDraft ignored ->
                throw VeiledOperationException.translated("error.veiled.map.action_handled_elsewhere");
            case MapEditorAction.SaveDraftAndExit ignored ->
                throw VeiledOperationException.translated("error.veiled.map.action_handled_elsewhere");
            case MapEditorAction.Exit ignored ->
                throw VeiledOperationException.translated("error.veiled.map.action_handled_elsewhere");
            case MapEditorAction.SaveAndExit ignored ->
                throw VeiledOperationException.translated("error.veiled.map.action_handled_elsewhere");
            case MapEditorAction.Cancel ignored ->
                throw VeiledOperationException.translated("error.veiled.map.action_handled_elsewhere");
            case MapEditorAction.InspectAcoustic ignored ->
                throw VeiledOperationException.translated("error.veiled.map.action_handled_elsewhere");
            case MapEditorAction.FitVerticalBounds ignored ->
                throw VeiledOperationException.translated("error.veiled.map.action_handled_elsewhere");
        }
    }

    private record CapturedCorner(UUID sessionId, String pageId, String regionId, net.minecraft.core.BlockPos position) {}
    private final Map<UUID, CapturedCorner> cartographyCorners = new HashMap<>();

    private void captureMapCorner(ServerPlayer admin, MapEditorAction.CaptureMapCorner action) {
        editorWorlds.requireCurrent(admin);
        var current = session(admin);
        current.workspace().requireEditable();
        var book = current.document().draft().cartography();
        if (book == null || !CartographyValidator.validId(action.regionId())) throw CartographyValidator.invalid("region");
        CartographyEdits.requirePage(book, action.pageId());
        if (action.first()) {
            cartographyCorners.put(admin.getUUID(), new CapturedCorner(current.sessionId(), action.pageId(), action.regionId(), admin.blockPosition()));
            return;
        }
        var first = cartographyCorners.remove(admin.getUUID());
        if (first == null || !first.sessionId().equals(current.sessionId()) || !first.pageId().equals(action.pageId())
                || !first.regionId().equals(action.regionId())) throw CartographyValidator.invalid("region");
        var a = first.position();
        var b = admin.blockPosition();
        var region = new MapWorldRegion(action.regionId(), action.name(),
            Math.min(a.getX(), b.getX()), Math.min(a.getY(), b.getY()), Math.min(a.getZ(), b.getZ()),
            Math.max(a.getX(), b.getX()) + 1, Math.max(a.getY(), b.getY()) + 1, Math.max(a.getZ(), b.getZ()) + 1, action.priority());
        editPage(admin, action.pageId(), page -> {
            var regions = new java.util.ArrayList<>(page.worldRegions());
            regions.add(region);
            return CartographyEdits.regions(page, regions);
        });
    }

    private void editPage(ServerPlayer admin, String pageId, UnaryOperator<MapPage> edit) {
        editCartography(admin, book -> CartographyEdits.replacePage(book, edit.apply(CartographyEdits.requirePage(book, pageId))));
    }

    private void editCartography(ServerPlayer admin, UnaryOperator<CartographyDefinition> edit) {
        mutate(admin, draft -> {
            if (draft.cartography() == null) throw CartographyValidator.invalid("pages");
            var replacement = edit.apply(draft.cartography());
            session(admin).document().validateCartographyMutation(replacement);
            draft.setCartography(replacement);
        });
    }

    public synchronized void setVerticalTolerance(ServerPlayer admin, EditorTarget target, double tolerance) {
        if (!Double.isFinite(tolerance) || tolerance <= 0) {
            throw VeiledOperationException.translated("error.veiled.map.tolerance_invalid", tolerance);
        }
        PositionRegion old = requireTarget(admin, target);
        mutate(admin, draft -> EditorTargets.set(draft, target,
            new PositionRegion(new PositionTarget(old.anchor(), old.radius(), tolerance))));
    }

    public synchronized void setVerticalBounds(ServerPlayer admin, int minY, int maxY) {
        editorWorlds.requireCurrent(admin);
        if (minY < admin.level().getMinY() || maxY > admin.level().getMaxY() || maxY < minY) {
            throw VeiledOperationException.translated("error.veiled.map.vertical_bounds_invalid", minY, maxY,
                admin.level().getMinY(), admin.level().getMaxY());
        }
        mutate(admin, draft -> draft.setVerticalBounds(new VerticalPlayBounds(minY, maxY)));
    }

    private void place(ServerPlayer admin, EditorTarget target) {
        editorWorlds.requireCurrent(admin);
        PositionRegion old = EditorTargets.get(draft(admin), target);
        PositionRegion placed = old == null ? fromPlayer(admin, 1.5)
            : new PositionRegion(new PositionTarget(
                new PositionAnchor(admin.getX(), admin.getY(), admin.getZ(), old.yaw(), old.pitch()),
                old.radius(), old.target().verticalTolerance()));
        mutate(admin, draft -> {
            EditorTargets.set(draft, target, placed);
            draft.expandVerticalBoundsFor(placed);
        });
    }

    private void clearTarget(ServerPlayer admin, EditorTarget target) {
        EditorTargets.get(draft(admin), target);
        mutate(admin, value -> EditorTargets.set(value, target, null));
    }

    private PositionRegion requireTarget(ServerPlayer admin, EditorTarget target) {
        MapDraft value = draft(admin);
        PositionRegion region = EditorTargets.get(value, target);
        if (region == null) throw VeiledOperationException.translated("error.veiled.map.target_not_placed", target.validationPath());
        return region;
    }

    public synchronized net.methanium.veiled.map.validation.ValidationReport validationReport(ServerPlayer admin) {
        MapDraft draft = editing(admin.getUUID());
        if (draft == null) throw VeiledOperationException.translated("error.veiled.map.no_edit_in_progress");
        validationCache.remove(admin.getUUID());
        var report = validation(draft.build(), admin.getUUID());
        publishChanged(admin.getUUID());
        return report;
    }

    private net.methanium.veiled.map.validation.ValidationReport validation(MapDefinition definition, UUID administrator) {
        return validation(definition, administrator, true);
    }

    private net.methanium.veiled.map.validation.ValidationReport validation(MapDefinition definition, UUID administrator, boolean full) {
        RuntimeMap runtime = editorWorlds.get(administrator);
        var workspace = workspaceFor(administrator);
        long draftRevision = workspace == null ? -1 : workspace.document().draftRevision();
        long worldRevision = editorWorlds.worldRevision(administrator);
        var compilation = workspace == null ? List.<net.methanium.veiled.map.validation.ValidationIssue>of()
            : workspace.compilationIssues(draftRevision, worldRevision);
        long tick = runtime == null ? 0 : runtime.level().getServer().getTickCount();
        var previous = validationCache.get(administrator);
        if (!full && previous != null && previous.draftRevision() == draftRevision
                && previous.runtime() == runtime && previous.worldRevision() == worldRevision
                && previous.definition().equals(definition) && previous.compilationIssues().equals(compilation)
                && tick - previous.checkedTick() < 200) return previous.report();
        try (var ignored = net.methanium.veiled.debug.performance.PerformanceTimer.start(
                net.methanium.veiled.debug.performance.PerformanceStage.MAP_EDITOR_VALIDATE)) {
            var issues = new java.util.ArrayList<>(maps.validateDefinition(definition, full).issues());
            if (!full && previous != null && previous.definition().cartography() == definition.cartography())
                issues.addAll(previous.report().issues().stream().filter(issue -> issue.code().startsWith("cartography.")).toList());
            if (runtime != null) issues.addAll(new net.methanium.veiled.map.validation.MapWorldValidator().validate(definition, runtime.level()).issues());
            issues.addAll(compilation);
            var report = new ValidationReport(issues);
            validationCache.put(administrator, new CachedValidation(draftRevision, worldRevision, runtime, tick,
                definition, compilation, report));
            return report;
        }
    }

    public synchronized void abandon(UUID administrator) {
        cartographyCorners.remove(administrator);
        MapEditorSession session = sessions.remove(administrator);
        if (session != null) {
            detach(session);
            notifyClosed(administrator, session.sessionId());
        }
    }

    public synchronized MapEditorWorkspace workspaceFor(UUID administrator) {
        var session = sessions.get(administrator);
        return session == null ? null : session.workspace();
    }

    public synchronized MapEditorWorkspace workspace(String mapId) { return workspaces.get(mapId); }

    public synchronized MapEditorWorkspace reserveWorkspace(MapDefinition definition) {
        if (workspaces.containsKey(definition.id())) throw new IllegalStateException("Workspace already exists");
        var workspace = new MapEditorWorkspace(UUID.randomUUID(), new MapEditorDocument(MapDraft.from(definition), definition.revision(), true));
        workspaces.put(definition.id(), workspace);
        return workspace;
    }

    public synchronized void forgetIdleWorkspace(MapEditorWorkspace workspace) {
        if (!workspace.participants().isEmpty() || workspace.state() == MapEditorWorkspace.State.SAVING)
            throw new IllegalStateException("Workspace still in use");
        workspaces.remove(workspace.mapId(), workspace);
    }

    public synchronized MapEditorWorkspace workspace(UUID id) {
        return workspaces.values().stream().filter(workspace -> workspace.id().equals(id)).findFirst().orElseThrow();
    }

    private MapEditorWorkspace newWorkspace(MapDraft draft, long revision, boolean persisted, RuntimeMap runtime) {
        var workspace = new MapEditorWorkspace(editorWorlds.workspaceId(runtime), new MapEditorDocument(draft, revision, persisted));
        workspace.ready(runtime);
        workspaces.put(draft.id(), workspace);
        return workspace;
    }

    private void attach(ServerPlayer admin, MapEditorWorkspace workspace) {
        cartographyCorners.remove(admin.getUUID());
        sessions.put(admin.getUUID(), workspace.attach(admin.getUUID()));
    }

    private void detach(MapEditorSession session) {
        worldBrush.clear(session.administrator());
        cartographyCorners.remove(session.administrator());
        var workspace = session.workspace();
        workspace.detach(session.administrator());
        if (workspace.participants().isEmpty() && workspace.state() != MapEditorWorkspace.State.SAVING)
            workspaces.remove(workspace.mapId(), workspace);
        else publishWorkspaceChanged(workspace);
    }

    private static void requireValidId(String id) {
        if (id == null || !id.matches("[a-z0-9_-]+")) {
            throw VeiledOperationException.translated("error.veiled.map.id_invalid", id);
        }
    }

    public synchronized void setDaySpawn(ServerPlayer admin, double radius) {
        PositionRegion placed = fromPlayer(admin, radius);
        mutate(admin, draft -> { draft.setDaySpawn(placed); draft.expandVerticalBoundsFor(placed); });
    }
    public synchronized void setMeetingArea(ServerPlayer admin, double radius) {
        PositionRegion placed = fromPlayer(admin, radius);
        mutate(admin, draft -> { draft.setMeetingArea(placed); draft.expandVerticalBoundsFor(placed); });
    }
    public synchronized void setDisplayName(ServerPlayer admin, String name) { mutate(admin, draft -> draft.setDisplayName(name)); }
    public synchronized void setGameDefaults(ServerPlayer admin, GameConfig config) {
        GameConfigValidator.validate(config);
        mutate(admin, draft -> draft.setGameDefaults(config));
    }
    public synchronized void setGameDefault(ServerPlayer admin, String setting, String value) {
        var definition = net.methanium.veiled.config.GameSettingCatalog.require(setting);
        setGameDefaults(admin, definition.set(draft(admin).gameDefaults(), value));
    }
    public synchronized void setMapRadius(ServerPlayer admin, double radius) {
        if (!Double.isFinite(radius) || radius < 0.1) {
            throw VeiledOperationException.translated("error.veiled.map.radius_invalid", radius);
        }
        if (draft(admin).playArea() == null) editorWorlds.requireCurrent(admin);
        mutate(admin, draft -> {
            PlayArea area = draft.playArea();
            if (area != null && !(area instanceof CircularPlayArea)) throw new IllegalArgumentException("Radius applies only to circular play areas");
            draft.setPlayArea(new CircularPlayArea(area == null ? admin.getX() : area.centerX(),
                area == null ? admin.getZ() : area.centerZ(), radius));
        });
    }
    public synchronized void setPlayAreaCenter(ServerPlayer admin) {
        editorWorlds.requireCurrent(admin);
        MapDraft draft = draft(admin);
        PlayArea area = draft.playArea();
        if (area == null) throw VeiledOperationException.translated("error.veiled.map.set_play_area_first");
        mutate(admin, value -> value.setPlayArea(area.translated(admin.getX() - area.centerX(), admin.getZ() - area.centerZ())));
    }
    public synchronized int addSlot(ServerPlayer admin) {
        MapDraft draft = draft(admin);
        mutate(admin, MapDraft::addPlayerSlot);
        return draft.playerSlots().size() - 1;
    }
    public synchronized void removeSlot(ServerPlayer admin, int index) {
        mutate(admin, draft -> draft.removePlayerSlot(index));
    }
    public synchronized void moveSlot(ServerPlayer admin, int from, int to) {
        mutate(admin, draft -> draft.moveSlot(from, to));
    }
    public synchronized void setSlotHouse(ServerPlayer admin, int index, double radius) {
        PositionRegion placed = fromPlayer(admin, radius);
        mutate(admin, draft -> { draft.setSlotHouse(index, placed); draft.expandVerticalBoundsFor(placed); });
    }
    public synchronized void clearSlotHouse(ServerPlayer admin, int index) { mutate(admin, draft -> draft.setSlotHouse(index, null)); }
    public synchronized void setSlotSeat(ServerPlayer admin, int index, double radius) {
        PositionRegion placed = fromPlayer(admin, radius);
        mutate(admin, draft -> { draft.setSlotMeetingSeat(index, placed); draft.expandVerticalBoundsFor(placed); });
    }
    public synchronized void clearSlotSeat(ServerPlayer admin, int index) { mutate(admin, draft -> draft.setSlotMeetingSeat(index, null)); }
    public synchronized void addExecutionPosition(ServerPlayer admin, double radius) {
        PositionRegion placed = fromPlayer(admin, radius);
        mutate(admin, draft -> { draft.addExecutionPosition(placed); draft.expandVerticalBoundsFor(placed); });
    }
    public synchronized void clearExecutionPositions(ServerPlayer admin) {
        mutate(admin, MapDraft::clearExecutionPositions);
    }
    public synchronized void setExecutionPosition(ServerPlayer admin, int index, double radius) {
        PositionRegion placed = fromPlayer(admin, radius);
        mutate(admin, draft -> { draft.setExecutionPosition(index, placed); draft.expandVerticalBoundsFor(placed); });
    }
    public synchronized void removeExecutionPosition(ServerPlayer admin, int index) {
        mutate(admin, draft -> draft.removeExecutionPosition(index));
    }

    public synchronized void insertSlot(ServerPlayer admin, int index) {
        mutate(admin, draft -> draft.insertPlayerSlot(index));
    }
    public synchronized void swapSlots(ServerPlayer admin, int first, int second) {
        mutate(admin, draft -> draft.swapPlayerSlots(first, second));
    }

    public synchronized void resize(ServerPlayer admin, EditorTarget target, double radius) {
        PositionRegion old = requireTarget(admin, target);
        mutate(admin, draft -> EditorTargets.set(draft, target, new PositionRegion(new PositionTarget(old.anchor(), radius, old.target().verticalTolerance()))));
    }

    public synchronized void rotate(ServerPlayer admin, EditorTarget target, float yaw, float pitch) {
        PositionRegion old = requireTarget(admin, target);
        if (pitch < -90 || pitch > 90) throw VeiledOperationException.translated("error.veiled.map.pitch_invalid", pitch);
        mutate(admin, draft -> EditorTargets.set(draft, target, new PositionRegion(new PositionTarget(
            new PositionAnchor(old.x(), old.y(), old.z(), yaw, pitch), old.radius(), old.target().verticalTolerance()))));
    }

    public synchronized void moveMarker(ServerPlayer admin, EditorTarget target) {
        editorWorlds.requireCurrent(admin);
        PositionRegion old = requireTarget(admin, target);
        PositionAnchor anchor = new PositionAnchor(admin.getX(), admin.getY(), admin.getZ(), old.yaw(), old.pitch());
        PositionRegion placed = new PositionRegion(new PositionTarget(anchor, old.radius(), old.target().verticalTolerance()));
        mutate(admin, draft -> {
            EditorTargets.set(draft, target, placed);
            draft.expandVerticalBoundsFor(placed);
        });
    }

    public synchronized void gotoMarker(ServerPlayer admin, EditorTarget target) {
        PositionRegion region = requireTarget(admin, target);
        net.methanium.veiled.server.MinecraftPlayerAdapter.teleport(admin, editorWorlds.require(admin.getUUID()).level(), region);
    }

    private void mutate(ServerPlayer admin, Consumer<MapDraft> mutation) {
        MapEditorSession session = session(admin);
        session.workspace().requireEditable();
        boolean changed = session.document().mutate(mutation, admin.getName().getString());
        if (changed) publishChanged(admin.getUUID());
    }

    private void publishChanged(UUID administrator) {
        publishWorkspaceChanged(sessions.get(administrator).workspace());
    }

    public synchronized void publishWorkspaceChanged(MapEditorWorkspace workspace) {
        for (var participant : workspace.participants())
            notifyChanged(participant.administrator(), status(participant.administrator()));
    }

    public synchronized void refreshWorldValidation() {
        for (var entry : sessions.entrySet()) {
            var runtime = editorWorlds.get(entry.getKey());
            if (runtime == null) continue;
            var cached = validationCache.get(entry.getKey());
            long worldRevision = editorWorlds.worldRevision(entry.getKey());
            var document = entry.getValue().document();
            if (cached != null && cached.runtime() == runtime && cached.draftRevision() == document.draftRevision()
                    && cached.worldRevision() == worldRevision && runtime.level().getServer().getTickCount() - cached.checkedTick() < 200
                    && cached.compilationIssues().equals(entry.getValue().workspace().compilationIssues(document.draftRevision(), worldRevision))) continue;
            var current = validation(entry.getValue().document().draft().build(), entry.getKey(), false);
            var previous = publishedValidation.get(entry.getKey());
            if (previous == null || !previous.issues().equals(current.issues())
                    || publishedWorldRevisions.getOrDefault(entry.getKey(), -1L) != worldRevision) {
                entry.getValue().document().refreshPresentation();
                publishChanged(entry.getKey());
            }
        }
    }

    public synchronized void tickWorldBrush() {
        for (var session : sessions.values()) {
            var runtime = session.workspace().runtime();
            if (runtime == null) continue;
            var player = runtime.level().getServer().getPlayerList().getPlayer(session.administrator());
            if (player == null) worldBrush.clear(session.administrator());
            else worldBrush.tick(player, session);
        }
    }

    private void notifyOpened(UUID administrator, MapEditorStatus status) {
        publishedWorldRevisions.put(administrator, editorWorlds.worldRevision(administrator));
        publishedValidation.put(administrator, status.validation());
        notifySafely("opened", administrator, () -> listener.opened(administrator, status));
    }

    private void notifyChanged(UUID administrator, MapEditorStatus status) {
        publishedWorldRevisions.put(administrator, editorWorlds.worldRevision(administrator));
        publishedValidation.put(administrator, status.validation());
        notifySafely("changed", administrator, () -> listener.changed(administrator, status));
    }

    private void notifyClosed(UUID administrator, UUID sessionId) {
        validationCache.remove(administrator);
        publishedWorldRevisions.remove(administrator);
        publishedValidation.remove(administrator);
        notifySafely("closed", administrator, () -> listener.closed(administrator, sessionId));
    }

    private void notifySafely(String event, UUID administrator, Runnable notification) {
        try {
            notification.run();
        } catch (RuntimeException failure) {
            net.methanium.veiled.Veiled.LOGGER.error(
                "Map editor {} listener notification failed for administrator {}",
                event, administrator, failure);
        }
    }

    private MapEditorSession session(ServerPlayer admin) {
        MapEditorSession session = sessions.get(admin.getUUID());
        if (session == null) throw VeiledOperationException.translated("error.veiled.map.no_edit_in_progress");
        return session;
    }

    private MapDraft draft(ServerPlayer admin) {
        MapDraft draft = editing(admin.getUUID());
        if (draft == null) throw VeiledOperationException.translated("error.veiled.map.no_edit_in_progress");
        return draft;
    }

    private PositionRegion fromPlayer(ServerPlayer player, double radius) {
        editorWorlds.requireCurrent(player);
        return new PositionRegion(player.getX(), player.getY(), player.getZ(), player.getYRot(), player.getXRot(), radius);
    }
}
