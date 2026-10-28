package net.methanium.veiled.client.screen;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.*;
import java.util.function.Predicate;
import net.methanium.veiled.client.ClientMapEditorState;
import net.methanium.veiled.client.CartographyEditClient;
import net.methanium.veiled.map.MapEditorAction;
import net.methanium.veiled.map.cartography.*;
import net.methanium.veiled.server.VeiledOperationException;
import net.methanium.veiled.client.screen.MapCanvasToolController.Tool;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.screens.*;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/** Pages, drawing, links and geographic setup share one canvas and one inspector. */
public final class MapCanvasEditorScreen extends CartographyEditorPanel {
    private enum Inspector { DRAWING, PAGE, LABEL, LINK, PROJECTION, REGIONS, SETTINGS }
    private final MapCanvasToolController tools = new MapCanvasToolController();
    private final LetterPaperRenderer paper = new LetterPaperRenderer();
    private final CartographyPageList pages = new CartographyPageList();
    private CartographyWorkspaceLayout layout;
    private MapCanvasTransform transform;
    private final Map<String, MapCanvasTransform> transforms = new HashMap<>();
    private String transformedPage;
    private Inspector inspector = Inspector.DRAWING;
    private boolean showPages, showInspector = true, panning, chooseTarget, chooseCopy, arrival, reciprocal = true;
    private boolean configured, rebuildPages;
    private ClientMapEditorState.CartographyStatus seenStatus;
    private long seenRevision = -1, selectionRevision = -1;
    private String sourceId, targetId, regionId;
    private String newPageId;
    private MapHotspot link;
    private MapPoint focus, labelPosition;
    private boolean replacingLink;
    private final Map<String, String> values = new HashMap<>();
    private final List<Caption> captions = new ArrayList<>();
    private final List<EditBox> fields = new ArrayList<>();
    private final List<FieldValidation> validations = new ArrayList<>();
    private record FieldValidation(EditBox box, Predicate<String> valid, String message, int y) {}
    private record Caption(String text, int x, int y, int color) {}
    private int row, inspectorScroll, inspectorContentHeight;
    private String error = "";
    private Button undo, redo, save;
    private boolean calibrating;
    private double worldX, worldZ;
    private final List<WorldXZ> calibrationWorld = new ArrayList<>();
    private final List<MapPoint> calibrationMap = new ArrayList<>();
    private java.util.concurrent.atomic.AtomicBoolean fillCancellation;

    public MapCanvasEditorScreen() { this(null); }
    public static boolean isCartographyEditor(Screen screen) { return screen instanceof CartographyEditorPanel; }
    public MapCanvasEditorScreen(Screen back) {
        super("screen.veiled.cartography.title", back);
        if (ClientMapEditorState.capturedRegionId() != null) {
            ClientMapEditorState.cartographyPage(ClientMapEditorState.capturedRegionPage()); inspector = Inspector.REGIONS;
        }
    }
    public void resumeRegionCapture() {
        ClientMapEditorState.cartographyPage(ClientMapEditorState.capturedRegionPage());
        cancelGesture(); inspector = Inspector.REGIONS; inspectorScroll = 0;
        arrival = chooseTarget = chooseCopy = false; link = null; values.clear();
        showPages = false; showInspector = true;
    }
    private MapPage source() {
        var book = ClientMapEditorState.cartography(); return book == null ? null : book.page(ClientMapEditorState.cartographyPage());
    }
    private MapPage page() {
        var book = ClientMapEditorState.cartography();
        return book == null ? null : arrival ? book.page(targetId) : source();
    }
    private MapCanvasTransform fit() {
        var page = page(); var bounds = layout.canvas();
        return MapCanvasTransform.fit(page.width(), page.height(), bounds.left() + 8, bounds.top() + 8, Math.max(1, bounds.width() - 16), Math.max(1, bounds.height() - 16));
    }
    @Override protected void init() {
        var previous = layout;
        layout = CartographyWorkspaceLayout.calculate(width, height, showPages, showInspector);
        if (previous == null || !previous.canvas().equals(layout.canvas())) { transform = null; transforms.clear(); }
        captions.clear(); fields.clear(); validations.clear();
        var view = ClientMapEditorState.view(); if (view == null) return;
        configured = view.cartography().configured();
        button("gui.veiled.back", 6, 6, 44, this::onClose);
        undo = button("screen.veiled.map_editor.undo", 54, 6, 44, () -> commit(new MapEditorAction.Undo()));
        redo = button("screen.veiled.map_editor.redo", 102, 6, 44, () -> commit(new MapEditorAction.Redo()));
        button("screen.veiled.map.fit", 150, 6, 44, () -> { if (page() != null) transform = fit(); });
        save = button("screen.veiled.map_editor.save", width - 66, 6, 60, () -> commit(new MapEditorAction.Save()));
        if (ClientMapEditorState.cartographyStatus() == ClientMapEditorState.CartographyStatus.FAILED)
            button("screen.veiled.cartography.retry", width - 100, height - 24, 94, ClientMapEditorState::retryCartography);
        if (!configured) {
            button("screen.veiled.cartography.create", width / 2 - 90, height / 2, 180, () -> commit(new MapEditorAction.CreateMap())); return;
        }
        int toolWidth = Math.min(42, (width - 12) / Tool.values().length);
        String[] symbols = {"S", "P", "E", "L", "[]", "[ ]", "F", "T", "R", "RP", "+"};
        for (var candidate : Tool.values()) {
            var button = addRenderableWidget(Button.builder(Component.literal((candidate == tools.tool ? ">" : "") + symbols[candidate.ordinal()]), ignored -> {
                cancelGesture(); tools.selectTool(candidate); setInspector(Inspector.DRAWING);
            }).bounds(6 + candidate.ordinal() * toolWidth, 32, toolWidth - 2, 20).build());
            button.setTooltip(Tooltip.create(Component.translatable("screen.veiled.cartography." + candidate.name().toLowerCase(Locale.ROOT))));
        }
        int navWidth = (width - 12) / 5;
        button("screen.veiled.map.pages", 6, 56, navWidth - 2, () -> { showPages = !showPages; showInspector = !showPages; rebuildWidgets(); });
        button("screen.veiled.cartography.page_properties", 6 + navWidth, 56, navWidth - 2, () -> setInspector(Inspector.PAGE));
        button("screen.veiled.cartography.projection", 6 + navWidth * 2, 56, navWidth - 2, () -> setInspector(Inspector.PROJECTION));
        button("screen.veiled.cartography.world_regions", 6 + navWidth * 3, 56, navWidth - 2, () -> setInspector(Inspector.REGIONS));
        button("screen.veiled.cartography.global_settings", 6 + navWidth * 4, 56, navWidth - 2, () -> setInspector(Inspector.SETTINGS));
        var book = ClientMapEditorState.cartography();
        if (book == null || source() == null) return;
        if (layout.pages() != null) pages.build(layout.pages(), font, book, chooseTarget ? targetId : source().id(),
            widget -> addRenderableWidget(widget), this::choosePage, () -> rebuildPages = true, this::newPage);
        if (layout.inspector() != null) buildInspector();
        syncTransform();
    }
    private void syncTransform() {
        if (page() == null) return;
        if (!page().id().equals(transformedPage)) {
            if (transform != null && transformedPage != null) transforms.put(transformedPage, transform);
            transform = transforms.get(page().id()); transformedPage = page().id();
        }
        if (transform == null) transform = fit();
    }

    private Button button(String key, int x, int y, int w, Runnable action) {
        return addRenderableWidget(Button.builder(Component.translatable(key), ignored -> action.run()).bounds(x, y, Math.max(16, w), 20).build());
    }
    private void setInspector(Inspector next) {
        var view = ClientMapEditorState.view();
        if (view != null && ClientMapEditorState.cartographyReady()) documentRevision = view.draftRevision();
        if (next != Inspector.LINK) { arrival = chooseTarget = false; link = null; }
        if (next != Inspector.PAGE) chooseCopy = false;
        if (next != Inspector.PROJECTION) calibrating = false;
        inspector = next; inspectorScroll = 0; values.clear(); error = ""; selectionRevision = documentRevision;
        showInspector = true; showPages = false; rebuildWidgets();
    }
    private void choosePage(String id) {
        if (chooseTarget) {
            targetId = id; focus = null; arrival = true; chooseTarget = false; showPages = false; showInspector = true;
        } else if (chooseCopy) {
            chooseCopy = false; showPages = false; showInspector = true;
            if (!id.equals(source().id())) {
                var action = new MapEditorAction.CopyMapDrawing(source().id(), id);
                if (source().drawing().pixels().tiles().isEmpty() && source().drawing().elements().isEmpty()) commit(action);
                else confirm("screen.veiled.cartography.copy_drawing", action);
            }
        } else {
            cancelGesture(); link = null; arrival = false; calibrating = false; calibrationWorld.clear(); calibrationMap.clear();
            ClientMapEditorState.cartographyPage(id); tools.selection.id = null; setInspector(Inspector.PAGE);
        }
        rebuildWidgets();
    }
    private void newPage() {
        setInspector(Inspector.PAGE); values.put("new_page", "true"); rebuildWidgets();
    }
    private void caption(String text) {
        var bounds = layout.inspector(); captions.add(new Caption(text, bounds.left() + 6, row, 0xFFDCCDA7)); row += 16;
    }
    private void action(String key, Runnable action) {
        var bounds = layout.inspector();
        var button = button(key, bounds.left() + 6, row, bounds.width() - 12, action);
        button.visible = row >= bounds.top() + 18 && row + 20 <= bounds.bottom() - 4; row += 24;
    }
    private EditBox field(String key, String initial, int limit, Predicate<String> valid) {
        var bounds = layout.inspector();
        caption(Component.translatable(key).getString());
        var box = new EditBox(font, bounds.left() + 6, row, bounds.width() - 12, 18, Component.translatable(key));
        box.setMaxLength(limit); box.setValue(values.getOrDefault(key, initial));
        values.putIfAbsent(key, initial);
        box.setResponder(value -> { values.put(key, value); box.setTextColor(valid.test(value) ? 0xFFE0E0E0 : 0xFFFF8888); });
        box.setTextColor(valid.test(box.getValue()) ? 0xFFE0E0E0 : 0xFFFF8888);
        box.visible = row >= bounds.top() + 18 && row + 18 <= bounds.bottom() - 4;
        fields.add(addRenderableWidget(box)); row += 22;
        String message = key.endsWith("color") ? "color_required"
            : key.contains("scale_") || key.contains("shear_") || key.contains("origin_") || key.contains("offset_") ? "number_required"
            : key.endsWith("page_width") || key.endsWith("page_height") ? "dimension_required"
            : key.contains("min_") || key.contains("max_") ? "bounds_required"
            : key.endsWith("priority") ? "integer_required" : "required";
        validations.add(new FieldValidation(box, valid, "screen.veiled.cartography." + message, row)); row += 12;
        return box;
    }
    private String value(String key) { return values.get("screen.veiled.cartography." + key); }
    private int number(String key) { return Integer.parseInt(value(key)); }
    private double decimal(String key) { return Double.parseDouble(value(key)); }
    private static boolean integer(String text) { try { Integer.parseInt(text); return true; } catch (NumberFormatException failure) { return false; } }
    private static boolean finite(String text) { try { return Double.isFinite(Double.parseDouble(text)); } catch (NumberFormatException failure) { return false; } }
    private static boolean color(String text) { return text.matches("[0-9a-fA-F]{6}|[fF]{2}[0-9a-fA-F]{6}"); }
    private void checked(Runnable action) {
        try { action.run(); error = ""; }
        catch (VeiledOperationException failure) { error = failure.messages().getFirst().getString(); }
        catch (IllegalArgumentException failure) { error = Component.translatable("screen.veiled.cartography.invalid_input").getString(); }
    }
    private boolean commit(MapEditorAction action) {
        if (!ClientMapEditorState.cartographyReady() && !(action instanceof MapEditorAction.CreateMap)) return false;
        return submit(action);
    }

    private void buildInspector() {
        var bounds = layout.inspector(); row = bounds.top() + 20 - inspectorScroll;
        switch (inspector) {
            case DRAWING -> {
                caption(Component.translatable("screen.veiled.cartography." + tools.tool.name().toLowerCase(Locale.ROOT)).getString());
                caption(Component.translatable("screen.veiled.cartography.grid_enabled").getString());
                field("screen.veiled.cartography.color", Integer.toHexString(tools.color), 8, MapCanvasEditorScreen::color);
                action("screen.veiled.cartography.apply", () -> checked(() -> {
                    if (!color(value("color"))) throw new IllegalArgumentException();
                    tools.color = (int) Long.parseLong(value("color"), 16) | 0xFF000000;
                }));
                if (tools.tool == Tool.POLYGON && !tools.polygon.isEmpty()) {
                    action("screen.veiled.cartography.confirm_polygon", this::finishPolygon);
                    action("screen.veiled.cartography.cancel_polygon", () -> { cancelGesture(); rebuildWidgets(); });
                }
                action("screen.veiled.cartography.hide_panel", () -> { showPages = showInspector = false; rebuildWidgets(); });
            }
            case PAGE -> pageInspector();
            case LABEL -> labelInspector();
            case LINK -> linkInspector();
            case PROJECTION -> projectionInspector();
            case REGIONS -> regionsInspector();
            case SETTINGS -> settingsInspector();
        }
        inspectorContentHeight = row + inspectorScroll - bounds.top();
    }

    private void pageInspector() {
        var page = source(); boolean creating = values.containsKey("new_page");
        field("screen.veiled.cartography.page_name", creating ? "" : page.displayName(), CartographyLimits.NAME_LENGTH, text -> !text.isBlank());
        action(creating ? "screen.veiled.cartography.add_page" : "screen.veiled.cartography.rename_page", () -> checked(() -> {
            if (value("page_name").isBlank()) throw new IllegalArgumentException();
            String id = creating ? UUID.randomUUID().toString() : page.id();
            if (commit(creating ? new MapEditorAction.AddPage(id, value("page_name")) : new MapEditorAction.RenamePage(id, value("page_name")))) {
                values.clear(); if (creating) newPageId = id;
            }
        }));
        if (creating) return;
        field("screen.veiled.cartography.page_width", Integer.toString(page.width()), 4, text -> integer(text) && Integer.parseInt(text) > 0 && Integer.parseInt(text) <= CartographyLimits.PAGE_DIMENSION);
        field("screen.veiled.cartography.page_height", Integer.toString(page.height()), 4, text -> integer(text) && Integer.parseInt(text) > 0 && Integer.parseInt(text) <= CartographyLimits.PAGE_DIMENSION);
        action("screen.veiled.cartography.dimensions", () -> checked(() -> commit(new MapEditorAction.SetPageDimensions(page.id(), number("page_width"), number("page_height")))));
        action("screen.veiled.cartography.copy_drawing", () -> { chooseCopy = true; showPages = true; showInspector = false; rebuildWidgets(); });
        action("screen.veiled.cartography.remove_page", () -> confirm("screen.veiled.cartography.remove_page", new MapEditorAction.RemovePage(page.id())));
    }
    private void labelInspector() {
        var selected = tools.selection.element(source());
        var label = selected instanceof MapElement.Label existing ? existing : null;
        field("screen.veiled.cartography.text", label == null ? "" : label.text(), CartographyLimits.LABEL_LENGTH, text -> !text.isBlank());
        field("screen.veiled.cartography.color", Integer.toHexString(label == null ? tools.color : label.color()), 8, MapCanvasEditorScreen::color);
        action("screen.veiled.cartography.apply", () -> checked(() -> {
            if (selectionRevision != documentRevision) throw CartographyValidator.invalid("stale");
            if (value("text").isBlank() || !color(value("color"))) throw new IllegalArgumentException();
            var replacement = new MapElement.Label(label == null ? UUID.randomUUID().toString() : label.id(), label == null ? labelPosition : label.position(),
                value("text"), (int) Long.parseLong(value("color"), 16) | 0xFF000000);
            if (commit(label == null ? new MapEditorAction.AddMapElement(source().id(), replacement) : new MapEditorAction.ReplaceMapElement(source().id(), replacement)))
                setInspector(Inspector.DRAWING);
        }));
        if (label != null) action("screen.veiled.cartography.delete", this::deleteSelection);
    }
    private void openLink(MapHotspot hotspot) {
        sourceId = source().id(); link = hotspot;
        replacingLink = source().hotspots().stream().anyMatch(existing -> existing.id().equals(hotspot.id()));
        var action = (MapHotspotAction.OpenPage) hotspot.action(); targetId = action.pageId(); focus = replacingLink ? action.focus() : null;
        reciprocal = !replacingLink; setInspector(Inspector.LINK);
    }
    private void linkInspector() {
        if (link == null) return;
        field("screen.veiled.cartography.region_name", link.label(), CartographyLimits.NAME_LENGTH, text -> !text.isBlank());
        field("screen.veiled.cartography.priority", Integer.toString(link.priority()), 11, MapCanvasEditorScreen::integer);
        var target = ClientMapEditorState.cartography().page(targetId);
        caption(target == null ? "?" : target.displayName());
        action("screen.veiled.cartography.link_target", () -> { chooseTarget = true; showPages = true; showInspector = false; rebuildWidgets(); });
        action("screen.veiled.cartography.select_arrival", () -> { arrival = true; rebuildWidgets(); });
        if (focus != null) caption("%d, %d".formatted((int) focus.x(), (int) focus.y()));
        if (arrival) action("screen.veiled.cartography.return_source", () -> { arrival = false; rebuildWidgets(); });
        if (!replacingLink) action(reciprocal ? "screen.veiled.cartography.reverse_on" : "screen.veiled.cartography.reverse_off", () -> { reciprocal = !reciprocal; rebuildWidgets(); });
        action("screen.veiled.cartography.apply_link", () -> checked(this::applyLink));
        action("gui.cancel", () -> { link = null; arrival = chooseTarget = false; setInspector(Inspector.DRAWING); });
        if (replacingLink) action("screen.veiled.cartography.delete", this::deleteSelection);
    }
    private void applyLink() {
        var target = ClientMapEditorState.cartography().page(targetId);
        if (selectionRevision != documentRevision) throw CartographyValidator.invalid("stale");
        if (target == null) throw CartographyValidator.invalid("link");
        if (!CartographyValidator.inside(target, focus)) throw CartographyValidator.invalid("focus");
        if (value("region_name").isBlank()) throw new IllegalArgumentException();
        var next = new MapHotspot(link.id(), value("region_name"), link.polygon(), number("priority"), new MapHotspotAction.OpenPage(targetId, focus));
        MapEditorAction action = replacingLink ? new MapEditorAction.ReplaceMapHotspot(sourceId, next) : new MapEditorAction.AddMapHotspot(sourceId, next);
        if (reciprocal && !replacingLink) {
            int left = Math.clamp((int) focus.x() - 3, 0, target.width() - 1), top = Math.clamp((int) focus.y() - 3, 0, target.height() - 1);
            int right = Math.min(target.width(), left + 6), bottom = Math.min(target.height(), top + 6);
            var reverse = new MapHotspot(UUID.randomUUID().toString(), next.label(), List.of(new MapPoint(left, top), new MapPoint(right, top),
                new MapPoint(right, bottom), new MapPoint(left, bottom)), next.priority(), new MapHotspotAction.OpenPage(sourceId, MapPolygons.interiorPoint(link.polygon())));
            action = new MapEditorAction.AddReciprocalMapHotspot(sourceId, next, reverse);
        }
        if (commit(action)) { arrival = false; link = null; setInspector(Inspector.DRAWING); }
    }

    private void projectionInspector() {
        caption(Component.translatable("screen.veiled.cartography.calibration_pairs", calibrationWorld.size()).getString());
        action("screen.veiled.cartography.use_position", this::captureAnchor);
        if (!calibrationWorld.isEmpty()) {
            action("screen.veiled.cartography.walk_calibration", () -> minecraft.gui.setScreen(null));
            action("gui.cancel", () -> { calibrationWorld.clear(); calibrationMap.clear(); calibrating = false; rebuildWidgets(); });
        }
        if (calibrating) caption(Component.translatable("screen.veiled.cartography.click_calibration").getString());
        var projection = source().projection();
        double[] initial = {projection.originX(), projection.originZ(), projection.offsetX(), projection.offsetY(), projection.scaleX(), projection.scaleY(), projection.shearX(), projection.shearY()};
        String[] names = {"origin_x", "origin_z", "offset_x", "offset_y", "scale_x", "scale_y", "shear_x", "shear_y"};
        for (int i = 0; i < names.length; i++) {
            field("screen.veiled.cartography." + names[i], Double.toString(initial[i]), 32, MapCanvasEditorScreen::finite);
        }
        action("screen.veiled.cartography.apply", () -> checked(() -> commit(new MapEditorAction.SetPageProjection(source().id(), manualProjection()))));
    }
    private MapProjection manualProjection() {
        var projection = new MapProjection(decimal("origin_x"), decimal("origin_z"), decimal("offset_x"), decimal("offset_y"), decimal("scale_x"), decimal("scale_y"), decimal("shear_x"), decimal("shear_y"));
        CartographyValidator.requireValidProjection(projection); return projection;
    }
    private void captureAnchor() {
        if (minecraft.player == null) return;
        worldX = minecraft.player.getX(); worldZ = minecraft.player.getZ(); calibrating = true; rebuildWidgets();
    }
    private void calibrateAt(MapPoint point) {
        var world = new WorldXZ(worldX, worldZ);
        if (calibrationWorld.contains(world)) throw new IllegalArgumentException();
        var worlds = new ArrayList<>(calibrationWorld); worlds.add(world);
        var points = new ArrayList<>(calibrationMap); points.add(point);
        if (worlds.size() == 3) {
            var projection = MapProjection.calibrate(worlds, points);
            if (!commit(new MapEditorAction.SetPageProjection(source().id(), projection))) return;
            calibrationWorld.clear(); calibrationMap.clear(); values.clear();
        } else { calibrationWorld.add(world); calibrationMap.add(point); }
        calibrating = false; rebuildWidgets();
    }

    private void regionsInspector() {
        var page = source();
        if (ClientMapEditorState.capturedRegionId() != null) {
            caption(Component.translatable("screen.veiled.cartography.first_captured").getString());
            action("screen.veiled.cartography.capture_second", this::captureRegion);
            action("screen.veiled.cartography.move_world", () -> minecraft.gui.setScreen(null));
            action("gui.cancel", () -> { ClientMapEditorState.capturedRegion(null, null, 0); rebuildWidgets(); });
            return;
        }
        action("screen.veiled.cartography.add_region", () -> { regionId = null; values.clear(); inspectorScroll = 0; rebuildWidgets(); });
        var region = page.worldRegions().stream().filter(candidate -> candidate.id().equals(regionId)).findFirst().orElse(null);
        field("screen.veiled.cartography.region_name", region == null ? page.displayName() : region.name(), CartographyLimits.NAME_LENGTH, text -> !text.isBlank());
        field("screen.veiled.cartography.priority", region == null ? "0" : Integer.toString(region.priority()), 11, MapCanvasEditorScreen::integer);
        if (region == null) action("screen.veiled.cartography.capture_first", this::captureRegion);
        else {
            int[] coordinates = {region.minX(), region.minY(), region.minZ(), region.maxX(), region.maxY(), region.maxZ()};
            String[] names = {"min_x", "min_y", "min_z", "max_x", "max_y", "max_z"};
            for (int i = 0; i < names.length; i++) {
                String name = names[i];
                field("screen.veiled.cartography." + name, Integer.toString(coordinates[i]), 11, text -> {
                    if (!integer(text)) return false;
                    String opposite = value((name.startsWith("min_") ? "max_" : "min_") + name.substring(4));
                    return opposite == null || !integer(opposite) || (name.startsWith("min_")
                        ? Integer.parseInt(text) < Integer.parseInt(opposite) : Integer.parseInt(text) > Integer.parseInt(opposite));
                });
            }
            action("screen.veiled.cartography.apply", () -> checked(() -> {
                var replacement = new MapWorldRegion(region.id(), value("region_name"), number("min_x"), number("min_y"), number("min_z"), number("max_x"), number("max_y"), number("max_z"), number("priority"));
                if (!CartographyValidator.validRegion(replacement)) throw new IllegalArgumentException();
                commit(new MapEditorAction.SetPageWorldRegions(page.id(), page.worldRegions().stream().map(candidate -> candidate.id().equals(region.id()) ? replacement : candidate).toList()));
            }));
            action("screen.veiled.cartography.delete", () -> commit(new MapEditorAction.SetPageWorldRegions(page.id(), page.worldRegions().stream().filter(candidate -> !candidate.id().equals(region.id())).toList())));
        }
        for (var candidate : page.worldRegions()) actionLiteral(candidate.name(), () -> { regionId = candidate.id(); values.clear(); inspectorScroll = 0; rebuildWidgets(); });
    }
    private void actionLiteral(String text, Runnable action) {
        var bounds = layout.inspector();
        var button = addRenderableWidget(Button.builder(Component.literal(font.plainSubstrByWidth(text, bounds.width() - 24)), ignored -> action.run())
            .bounds(bounds.left() + 6, row, bounds.width() - 12, 20).build());
        button.visible = row >= bounds.top() + 18 && row + 20 <= bounds.bottom() - 4; row += 24;
    }
    private void captureRegion() {
        checked(() -> {
            String pending = ClientMapEditorState.capturedRegionId();
            if (pending != null) {
                if (commit(new MapEditorAction.CaptureMapCorner(ClientMapEditorState.capturedRegionPage(), pending, false, ClientMapEditorState.capturedRegionPriority(), ClientMapEditorState.capturedRegionName()))) {
                    ClientMapEditorState.capturedRegion(null, null, 0); rebuildWidgets();
                }
            } else {
                String id = UUID.randomUUID().toString(); int priority = number("priority"); String name = value("region_name");
                if (name.isBlank()) throw new IllegalArgumentException();
                if (commit(new MapEditorAction.CaptureMapCorner(source().id(), id, true, priority, name))) {
                    ClientMapEditorState.capturedRegion(id, source().id(), priority); ClientMapEditorState.capturedRegionName(name);
                    ClientMapEditorState.capturedRegionCorner(minecraft.player.blockPosition());
                    inspectorScroll = 0;
                    minecraft.gui.setScreen(null);
                }
            }
        });
    }
    private void settingsInspector() {
        var book = ClientMapEditorState.cartography();
        caption(Component.translatable("screen.veiled.cartography.global_settings").getString());
        action(book.automaticPageSelection() ? "screen.veiled.cartography.auto_on" : "screen.veiled.cartography.auto_off",
            () -> commit(new MapEditorAction.SetMapSettings(!book.automaticPageSelection(), book.fallback())));
        action(book.fallback() == CartographyDefinition.PageFallback.BASE_PAGE ? "screen.veiled.cartography.fallback_base" : "screen.veiled.cartography.fallback_last",
            () -> commit(new MapEditorAction.SetMapSettings(book.automaticPageSelection(), book.fallback() == CartographyDefinition.PageFallback.BASE_PAGE
                ? CartographyDefinition.PageFallback.LAST_OPENED : CartographyDefinition.PageFallback.BASE_PAGE)));
        action("screen.veiled.cartography.set_base", () -> commit(new MapEditorAction.SetBasePage(source().id())));
        action("screen.veiled.cartography.disable", () -> confirm("screen.veiled.cartography.disable", new MapEditorAction.DisableMap()));
    }
    private void confirm(String key, MapEditorAction action) {
        minecraft.gui.setScreen(new ConfirmScreen(confirmed -> {
            if (confirmed) commit(action); minecraft.gui.setScreen(this);
        }, Component.translatable(key), Component.translatable(action instanceof MapEditorAction.CopyMapDrawing ? "screen.veiled.cartography.confirm_replace" : "screen.veiled.cartography.confirm_delete")) {
            @Override public boolean isPauseScreen() { return false; }
        });
    }

    private void cancelGesture() {
        if (fillCancellation != null) { fillCancellation.set(true); fillCancellation = null; }
        tools.cancel(); panning = false;
        ClientMapEditorState.pendingStroke(List.of());
    }
    @Override public void tick() {
        super.tick(); var view = ClientMapEditorState.view(); if (view == null) return;
        boolean editable = !view.saving() && !CartographyEditClient.pending() && (!configured || ClientMapEditorState.cartographyReady());
        if (undo != null) { undo.active = view.canUndo() && editable; redo.active = view.canRedo() && editable; save.active = editable; }
        if (ClientMapEditorState.cartographyReady()) documentRevision = view.draftRevision();
        if (seenStatus != ClientMapEditorState.cartographyStatus()) { seenStatus = ClientMapEditorState.cartographyStatus(); rebuildPages = true; }
        if (newPageId != null && ClientMapEditorState.cartographyReady() && ClientMapEditorState.cartography().page(newPageId) != null) {
            ClientMapEditorState.cartographyPage(newPageId); newPageId = null;
        }
        if (seenRevision != view.cartography().revision()) {
            cancelGesture(); seenRevision = view.cartography().revision();
            if (inspector != Inspector.LINK && inspector != Inspector.LABEL) { values.clear(); selectionRevision = documentRevision; }
            rebuildPages = true;
        }
        if (configured != view.cartography().configured()) {
            documentRevision = view.draftRevision(); inspector = Inspector.DRAWING; arrival = false; link = null; values.clear(); rebuildPages = true;
        }
        if (page() != null && !page().id().equals(transformedPage)) { cancelGesture(); syncTransform(); rebuildPages = true; }
        if (rebuildPages) {
            // Keep keyboard focus while rebuilding a filtered list.
            boolean searchFocused = getFocused() instanceof EditBox box && !fields.contains(box);
            rebuildPages = false; rebuildWidgets();
            if (searchFocused) for (var child : children()) if (child instanceof EditBox box && !fields.contains(box)) { setFocused(box); break; }
        }
    }
    private MapPoint point(double x, double y) {
        var point = transform.toCanvas(x, y); var page = page();
        return new MapPoint(Math.clamp(Math.floor(point.x()), 0, page.width() - 1), Math.clamp(Math.floor(point.y()), 0, page.height() - 1));
    }
    @Override public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (page() == null || transform == null || !layout.canvas().contains(event.x(), event.y()))
            return super.mouseClicked(event, doubleClick);
        if (event.button() == InputConstants.MOUSE_BUTTON_MIDDLE || tools.tool == Tool.PAN) { panning = true; return true; }
        if (!ClientMapEditorState.cartographyReady() || CartographyEditClient.pending() || fillCancellation != null) return true;
        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) return super.mouseClicked(event, doubleClick);
        var raw = transform.toCanvas(event.x(), event.y());
        if (raw.x() < 0 || raw.y() < 0 || raw.x() >= page().width() || raw.y() >= page().height()) return true;
        MapPoint point = point(event.x(), event.y());
        if (arrival) { focus = point; rebuildWidgets(); return true; }
        if (calibrating) { checked(() -> calibrateAt(point)); return true; }
        if (tools.tool == Tool.TEXT) {
            tools.selection.id = null; labelPosition = point; setInspector(Inspector.LABEL); return true;
        }
        if (tools.tool == Tool.FILL) { fillAt(point); return true; }
        checked(() -> tools.begin(page(), point, new MapPoint(event.x(), event.y()), transform.scale(), doubleClick));
        if (tools.tool == Tool.SELECT) {
            var hotspot = tools.selection.hotspot(page());
            if (hotspot != null) openLink(hotspot);
            else if (tools.selection.element(page()) != null) setInspector(Inspector.LABEL);
            else setInspector(Inspector.DRAWING);
        } else if (tools.tool == Tool.POLYGON) rebuildWidgets();
        return true;
    }
    private void fillAt(MapPoint point) {
        var snapshot = page();
        var view = ClientMapEditorState.view();
        var cancelled = new java.util.concurrent.atomic.AtomicBoolean();
        fillCancellation = cancelled;
        int color = tools.color;
        java.util.concurrent.CompletableFuture.supplyAsync(() -> PixelPainting.fill(snapshot.drawing().pixels(),
            snapshot.width(), snapshot.height(), (int) point.x(), (int) point.y(), color, 32_000_000, cancelled::get))
            .whenComplete((spans, failure) -> minecraft.execute(() -> {
                if (fillCancellation != cancelled) return;
                fillCancellation = null;
                var current = ClientMapEditorState.view();
                if (cancelled.get() || current == null || !current.sessionId().equals(view.sessionId())
                        || current.draftRevision() != view.draftRevision()) return;
                if (failure != null) { error = Component.translatable("screen.veiled.cartography.invalid_input").getString(); return; }
                if (!spans.isEmpty()) commit(new MapEditorAction.PaintMapPixels(snapshot.id(), spans));
            }));
    }
    @Override public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (panning && transform != null) { transform = transform.pan(dx, dy); return true; }
        if (ClientMapEditorState.cartographyReady() && !CartographyEditClient.pending() && transform != null && page() != null && !arrival) {
            try { if (tools.drag(page(), point(event.x(), event.y()), transform.scale())) return true; }
            catch (IllegalArgumentException failure) { cancelGesture(); error = failure.getMessage(); }
        }
        return super.mouseDragged(event, dx, dy);
    }
    @Override public boolean mouseReleased(MouseButtonEvent event) {
        if (panning) { panning = false; return true; }
        if (event.button() == InputConstants.MOUSE_BUTTON_LEFT && ClientMapEditorState.cartographyReady() && transform != null && page() != null && !arrival) {
            // Include the final cursor cell even when no intermediate drag event arrived.
            try { if (layout.canvas().contains(event.x(), event.y())) tools.drag(page(), point(event.x(), event.y()), transform.scale()); }
            catch (IllegalArgumentException failure) { cancelGesture(); error = failure.getMessage(); return true; }
            var action = tools.release(page(), new MapPoint(event.x(), event.y()), transform.scale());
            if (action != null) { commit(action); return true; }
            if (tools.tool == Tool.HOTSPOT && !tools.polygon.isEmpty()) { finishPolygon(); return true; }
        }
        return super.mouseReleased(event);
    }
    @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        if (layout.pages() != null && layout.pages().contains(x, y)) { pages.offset = Math.max(0, pages.offset - (int) vertical); rebuildWidgets(); return true; }
        if (layout.inspector() != null && layout.inspector().contains(x, y)) {
            inspectorScroll = Math.clamp(inspectorScroll - (int) (vertical * 24), 0, Math.max(0, inspectorContentHeight - layout.inspector().height() + 12)); rebuildWidgets(); return true;
        }
        if (transform != null && layout.canvas().contains(x, y)) { transform = transform.zoom(x, y, Math.pow(1.15, vertical)); return true; }
        return super.mouseScrolled(x, y, horizontal, vertical);
    }
    private void deleteSelection() {
        if (source() == null) return;
        MapEditorAction action = tools.selection.element(source()) != null ? new MapEditorAction.RemoveMapElement(source().id(), tools.selection.id)
            : new MapEditorAction.RemoveMapHotspot(source().id(), tools.selection.id);
        if (commit(action)) { tools.selection.id = null; link = null; arrival = false; setInspector(Inspector.DRAWING); }
    }
    private void finishPolygon() {
        if (source() == null || !tools.finishPolygon()) { error = Component.translatable("validation.veiled.cartography.polygon").getString(); return; }
        openLink(new MapHotspot(UUID.randomUUID().toString(), source().displayName(), List.copyOf(tools.polygon), 0,
            new MapHotspotAction.OpenPage(source().id(), MapPolygons.interiorPoint(tools.polygon)))); tools.polygon.clear();
    }
    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        // Background and paper precede widgets so side panels never get covered by the canvas.
        if (layout == null) return;
        graphics.fill(0, 0, width, 80, 0xD0181D19);
        graphics.fill(0, height - 24, width, height, 0xD0181D19);
        for (var bounds : new UiRect[] {layout.pages(), layout.inspector()}) if (bounds != null)
            graphics.fill(bounds.left(), bounds.top(), bounds.right(), bounds.bottom(), 0xE01C211D);
        if (configured && page() != null && transform != null) {
            var bounds = layout.canvas();
            paper.extract(graphics, bounds, Objects.hash(editorSession, page().id()), false, false);
            var page = page();
            if (inspector == Inspector.PROJECTION && !calibrating) {
                try { page = CartographyEdits.projection(page, manualProjection()); }
                catch (IllegalArgumentException | VeiledOperationException ignored) { }
            }
            List<PixelSpan> spans = tools.pixels(); var pending = CartographyEditClient.pixelPreview();
            if (spans.isEmpty() && pending != null && pending.pageId().equals(page.id())) spans = pending.spans();
            List<MapPoint> polygon = tools.movedPolygon.isEmpty() ? tools.polygon : tools.movedPolygon;
            if (inspector == Inspector.LINK && !arrival && link != null && tools.movedPolygon.isEmpty()) {
                var closed = new ArrayList<>(link.polygon()); closed.add(link.polygon().getFirst()); polygon = closed;
            }
            MapElement preview = tools.preview != null ? tools.preview : CartographyEditClient.preview();
            if (preview == null && inspector == Inspector.LABEL && selectionRevision == documentRevision && !value("text").isBlank() && color(value("color"))) {
                var selected = tools.selection.element(source());
                var label = selected instanceof MapElement.Label existing ? existing : null;
                preview = new MapElement.Label(label == null ? "preview" : label.id(), label == null ? labelPosition : label.position(),
                    value("text"), (int) Long.parseLong(value("color"), 16) | 0xFF000000);
            }
            MapCanvasRenderer.render(graphics, page, transform, new MapRenderOptions(true, true, arrival ? null : tools.selection.id,
                preview, arrival ? List.of() : polygon, minecraft.player, spans), bounds);
            if (arrival && focus != null) {
                graphics.enableScissor(bounds.left(), bounds.top(), bounds.right(), bounds.bottom());
                var position = transform.toScreen(focus); graphics.fill((int) position.x() - 3, (int) position.y() - 3, (int) position.x() + 4, (int) position.y() + 4, 0xFFE46820);
                graphics.disableScissor();
            }
            if (inspector == Inspector.REGIONS) renderRegions(graphics, page, bounds);
        }
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        var view = ClientMapEditorState.view();
        if (view != null && width >= 480) graphics.text(font, font.plainSubstrByWidth(view.displayName(), width - 274), 202, 12, 0xFFDCCDA7, false);
        if (!configured) { graphics.centeredText(font, Component.translatable("screen.veiled.map.no_map"), width / 2, height / 2 - 20, 0xFFFFFFFF); return; }
        if (layout.pages() != null) graphics.text(font, Component.translatable(chooseTarget ? "screen.veiled.cartography.link_target" : chooseCopy ? "screen.veiled.cartography.copy_drawing" : "screen.veiled.map.pages"), layout.pages().left() + 4, layout.pages().top() + 3, 0xFFDCCDA7, false);
        if (layout.inspector() != null) {
            var bounds = layout.inspector(); graphics.enableScissor(bounds.left(), bounds.top() + 18, bounds.right(), bounds.bottom());
            for (var caption : captions) graphics.text(font, font.plainSubstrByWidth(caption.text(), bounds.width() - 12), caption.x(), caption.y(), caption.color(), false);
            for (var validation : validations) if (!validation.valid().test(validation.box().getValue()))
                graphics.text(font, font.plainSubstrByWidth(Component.translatable(validation.message()).getString(), bounds.width() - 12), bounds.left() + 6, validation.y(), 0xFFFF8888, false);
            graphics.disableScissor();
            graphics.text(font, Component.translatable("screen.veiled.cartography.properties"), bounds.left() + 6, bounds.top() + 3, 0xFFFFFFFF, false);
        }
        String status = error;
        if (status.isEmpty() && !ClientMapEditorState.cartographyReady()) status = Component.translatable(ClientMapEditorState.cartographyStatus() == ClientMapEditorState.CartographyStatus.FAILED ? "screen.veiled.cartography.load_failed" : "screen.veiled.map.loading").getString();
        if (status.isEmpty() && (inspector == Inspector.LINK || inspector == Inspector.LABEL) && selectionRevision != documentRevision) status = Component.translatable("error.veiled.map.editor_action_stale").getString();
        if (status.isEmpty() && page() != null) status = page().displayName() + " | " + Component.translatable("screen.veiled.cartography." + tools.tool.name().toLowerCase(Locale.ROOT)).getString() + " | " + Math.round(transform.scale() * 100) + "%";
        graphics.text(font, font.plainSubstrByWidth(status, width - 12), 6, height - 18, 0xFFDCCDA7, false);
    }
    private void renderRegions(GuiGraphicsExtractor graphics, MapPage page, UiRect bounds) {
        graphics.enableScissor(bounds.left(), bounds.top(), bounds.right(), bounds.bottom());
        for (var region : page.worldRegions()) {
            var projection = page.projection();
            MapCanvasRenderer.outline(graphics, transform, List.of(projection.project(region.minX(), region.minZ()), projection.project(region.maxX(), region.minZ()),
                projection.project(region.maxX(), region.maxZ()), projection.project(region.minX(), region.maxZ())), region.id().equals(regionId) ? 0xFFE46820 : 0xAA367FA0, true);
        }
        graphics.disableScissor();
    }
    @Override public void onClose() { cancelGesture(); super.onClose(); }
}
