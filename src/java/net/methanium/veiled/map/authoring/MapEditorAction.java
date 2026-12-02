package net.methanium.veiled.map.authoring;

import net.methanium.veiled.map.cartography.editing.*;
import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.map.cartography.raster.*;
import net.methanium.veiled.map.cartography.validation.*;

import net.methanium.veiled.map.authoring.target.EditorTarget;
import net.methanium.veiled.map.model.geometry.PlayArea;

import java.util.List;
import java.util.UUID;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.map.navigation.PathLink;

public sealed interface MapEditorAction {
    record PutLocation(net.methanium.veiled.map.spatial.NamedLocation location) implements MapEditorAction {}
    record RemoveLocation(String id) implements MapEditorAction {}
    record PutTriggerVolume(net.methanium.veiled.map.spatial.TriggerVolume volume) implements MapEditorAction {}
    record RemoveTriggerVolume(String id) implements MapEditorAction {}
    record CreateMap() implements MapEditorAction {}
    record StartWorldBrush(String pageId, int color, int diameter, boolean outline, boolean restrictY, int minY, int maxY,
            CartographyPaintSource source) implements MapEditorAction {
        public StartWorldBrush { java.util.Objects.requireNonNull(source); }
        public StartWorldBrush(String pageId, int color, int diameter, boolean outline, boolean restrictY, int minY, int maxY) {
            this(pageId, color, diameter, outline, restrictY, minY, maxY, CartographyPaintSource.MANUAL);
        }
    }
    record ControlWorldBrush(Command command) implements MapEditorAction {
        public enum Command { PAUSE, CONTINUE, FINISH, CLOSE, DISCARD }
    }
    record DisableMap() implements MapEditorAction {}
    record AddPage(String pageId, String displayName, int width, int height, MapProjection projection) implements MapEditorAction {
        public AddPage(String pageId, String displayName) { this(pageId, displayName, 0, 0, null); }
    }
    record RemovePage(String pageId) implements MapEditorAction {}
    record RedirectRemovePage(String pageId, String destinationPageId) implements MapEditorAction {}
    record MoveMapPage(String pageId, int index) implements MapEditorAction {}
    record DuplicateMapPage(String sourcePageId, String pageId, String name) implements MapEditorAction {}
    record RenamePage(String pageId, String name) implements MapEditorAction {}
    record SetBasePage(String pageId) implements MapEditorAction {}
    record SetMapSettings(boolean automaticSelection, CartographyDefinition.PageFallback fallback) implements MapEditorAction {}
    record SetMapPalette(java.util.Map<String, Integer> colors) implements MapEditorAction {
        public SetMapPalette { colors = java.util.Map.copyOf(colors); }
    }
    record SetPageProjection(String pageId, MapProjection projection) implements MapEditorAction {}
    record SetPageDimensions(String pageId, int width, int height, Mode mode) implements MapEditorAction {
        public enum Mode { PRESERVE, CROP, RESAMPLE }
        public SetPageDimensions(String pageId, int width, int height) { this(pageId, width, height, Mode.PRESERVE); }
    }
    record PaintMapPixels(String pageId, List<PixelSpan> spans) implements MapEditorAction {
        public PaintMapPixels {
            spans = List.copyOf(spans);
            if (spans.size() > CartographyLimits.PIXEL_SPANS
                    || spans.stream().mapToLong(PixelSpan::length).sum() > (long) CartographyLimits.PAGE_DIMENSION * CartographyLimits.PAGE_DIMENSION)
                throw new IllegalArgumentException("Pixel gesture is too large");
        }
    }
    record PaintMapTerrain(String pageId, List<PixelSpan> coverage) implements MapEditorAction {
        public PaintMapTerrain {
            coverage = List.copyOf(coverage);
            long cells = coverage.stream().mapToLong(PixelSpan::length).sum();
            if (coverage.size() > CartographyLimits.PIXEL_SPANS || cells > CartographyLimits.TERRAIN_CELLS_PER_ACTION)
                throw new IllegalArgumentException("Terrain gesture exceeds sampling budget");
            if (coverage.stream().anyMatch(span -> span.color() != 0xFFFFFFFF))
                throw new IllegalArgumentException("Invalid terrain coverage mask");
        }
    }
    record EditPageWindow(String pageId, MapPageWindow window, boolean discardOutside) implements MapEditorAction {
        public EditPageWindow { java.util.Objects.requireNonNull(window); }
    }
    record AddMapElement(String pageId, MapElement element) implements MapEditorAction {}
    record ReplaceMapElement(String pageId, MapElement element) implements MapEditorAction {}
    record RemoveMapElement(String pageId, String elementId) implements MapEditorAction {}
    record AddMapHotspot(String pageId, MapHotspot hotspot) implements MapEditorAction {}
    record AddReciprocalMapHotspot(String pageId, MapHotspot hotspot, MapHotspot reverse) implements MapEditorAction {}
    record ReplaceMapHotspot(String pageId, MapHotspot hotspot) implements MapEditorAction {}
    record RemoveMapHotspot(String pageId, String hotspotId) implements MapEditorAction {}
    record SetPageWorldRegions(String pageId, List<MapWorldRegion> regions) implements MapEditorAction {
        public SetPageWorldRegions { regions = List.copyOf(regions); }
    }
    record PutMapWorldRegion(String pageId, MapWorldRegion region) implements MapEditorAction {}
    record RemoveMapWorldRegion(String pageId, String regionId) implements MapEditorAction {}
    record CopyMapDrawing(String pageId, String sourcePageId) implements MapEditorAction {}
    record CaptureMapCorner(String pageId, String regionId, boolean first, int priority, String name) implements MapEditorAction {
        public CaptureMapCorner(String pageId, String regionId, boolean first, int priority) { this(pageId, regionId, first, priority, regionId); }
    }
    sealed interface PathEdit extends MapEditorAction {}
    record CreatePathPoint(UUID pointId, double x, double y, double z) implements PathEdit {}
    record ConnectPathPoints(UUID linkId, UUID fromId, UUID toId, PathLink.Direction direction) implements PathEdit {}
    record DeletePathPoint(UUID pointId) implements PathEdit {}
    record DeletePathLink(UUID linkId) implements PathEdit {}
    record MovePathPoint(UUID pointId, double x, double y, double z) implements PathEdit {}
    record SplitPathLink(UUID linkId, UUID pointId, UUID firstLinkId, UUID secondLinkId,
                         double x, double y, double z) implements PathEdit {}
    record EditPathBinding(UUID objectId, DestinationKey unresolved, Mode mode, UUID pointId) implements PathEdit {
        public enum Mode { REPLACE, ADD, REMOVE, AUTOMATIC }

        public EditPathBinding(UUID objectId, Mode mode, UUID pointId) {
            this(objectId, null, mode, pointId);
        }

        public EditPathBinding {
            if ((objectId == null) == (unresolved == null)) throw new IllegalArgumentException("Invalid destination identity");
            java.util.Objects.requireNonNull(mode);
            if (unresolved != null && mode != Mode.AUTOMATIC) throw new IllegalArgumentException("Unknown destination object");
            if ((mode == Mode.AUTOMATIC) != (pointId == null)) throw new IllegalArgumentException("Invalid binding edit");
        }

        public String fingerprint(long expectedRevision) {
            String identity = objectId == null ? unresolved.digest() : objectId.toString();
            return expectedRevision + "/" + identity + "/" + mode.name() + "/" + pointId;
        }
    }
    record Place(EditorTarget target) implements MapEditorAction {}
    record Clear(EditorTarget target) implements MapEditorAction {}
    record Goto(EditorTarget target) implements MapEditorAction {}
    record GotoIssue(String code, String path, EditorTarget target) implements MapEditorAction {}
    record Resize(EditorTarget target, double radius) implements MapEditorAction {}
    record SetVerticalTolerance(EditorTarget target, double tolerance) implements MapEditorAction {}
    record Rotate(EditorTarget target, float yaw, float pitch) implements MapEditorAction {}
    record Undo() implements MapEditorAction {}
    record Redo() implements MapEditorAction {}
    record UndoCartography() implements MapEditorAction {}
    record RedoCartography() implements MapEditorAction {}
    record AddSlot() implements MapEditorAction {}
    record InsertSlot(int index) implements MapEditorAction {}
    record RemoveSlot(int index) implements MapEditorAction {}
    record MoveSlot(int from, int to) implements MapEditorAction {}
    record SwapSlots(int first, int second) implements MapEditorAction {}
    record AddExecution(double radius) implements MapEditorAction {}
    record RemoveExecution(int index) implements MapEditorAction {}
    record SetPlayAreaRadius(double radius) implements MapEditorAction {}
    record SetPlayArea(PlayArea area) implements MapEditorAction {}
    record SetPlayAreaCenter() implements MapEditorAction {}
    record SetVerticalBounds(int minY, int maxY) implements MapEditorAction {}
    record SetDisplayName(String name) implements MapEditorAction {}
    record SetGameDefault(String setting, String value) implements MapEditorAction {}
    record RecoverSave() implements MapEditorAction {}
    record Save() implements MapEditorAction {}
    record SaveDraft() implements MapEditorAction {}
    record SaveAndExit() implements MapEditorAction {}
    record Cancel() implements MapEditorAction {}
    record InspectAcoustic() implements MapEditorAction {}
    record FitVerticalBounds() implements MapEditorAction {}
    record SaveDraftAndExit() implements MapEditorAction {}
    record Exit() implements MapEditorAction {}
}
