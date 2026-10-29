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
    private final Map<String, Map<String, String>> formDrafts = new HashMap<>();
    private final List<Caption> captions = new ArrayList<>();
    private final List<EditBox> fields = new ArrayList<>();
    private final List<FieldValidation> validations = new ArrayList<>();
    private record FieldValidation(EditBox box, Predicate<String> valid, String message, int y) {}
    private record Caption(String text, int x, int y, int color) {}
    private int row, inspectorScroll, inspectorContentHeight;
    private String error = "";
    private Button undo, redo, save;
    private boolean calibrating, advancedCalibration, eyedropper;
    private boolean brushOutline, brushRestrictY;
    private net.methanium.veiled.network.payload.WorldBrushStatePayload seenBrush;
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
        if (previous != null && !previous.canvas().equals(layout.canvas())) {
            double dx = (layout.canvas().left() + layout.canvas().right() - previous.canvas().left() - previous.canvas().right()) / 2.0;
            double dy = (layout.canvas().top() + layout.canvas().bottom() - previous.canvas().top() - previous.canvas().bottom()) / 2.0;
            if (transform != null) transform = transform.pan(dx, dy);
            transforms.replaceAll((id, saved) -> saved.pan(dx, dy));
        }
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
            button.active = candidate != tools.tool || inspector != Inspector.DRAWING || !showInspector;
        }
        int navWidth = (width - 12) / 5;
        button("screen.veiled.map.pages", 6, 56, navWidth - 2, () -> { showPages = true; showInspector = false; rebuildWidgets(); }).active = !showPages;
        Inspector[] tabs = {Inspector.PAGE, Inspector.PROJECTION, Inspector.REGIONS, Inspector.SETTINGS};
        String[] tabKeys = {"page_properties", "projection", "world_regions", "global_settings"};
        for (int i = 0; i < tabs.length; i++) {
            var tab = tabs[i];
            button("screen.veiled.cartography." + tabKeys[i], 6 + navWidth * (i + 1), 56, navWidth - 2, () -> setInspector(tab))
                .active = !showInspector || showPages || inspector != tab;
        }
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
        var button = addRenderableWidget(Button.builder(Component.translatable(key), ignored -> action.run()).bounds(x, y, Math.max(16, w), 20).build());
        button.setTooltip(Tooltip.create(Component.translatable(key)));
        return button;
    }
    private void setInspector(Inspector next) {
        var view = ClientMapEditorState.view();
        if (view != null && ClientMapEditorState.cartographyReady()) documentRevision = view.draftRevision();
        if (next != Inspector.LINK) { arrival = chooseTarget = false; link = null; }
        if (next != Inspector.PAGE) chooseCopy = false;
        if (next != Inspector.PROJECTION) calibrating = false;
        String pageId = source() == null ? "" : source().id();
        if (inspector != Inspector.LINK && inspector != Inspector.LABEL) formDrafts.put(pageId + "/" + inspector, new HashMap<>(values));
        inspector = next; inspectorScroll = 0; values.clear();
        if (next != Inspector.LINK && next != Inspector.LABEL) values.putAll(formDrafts.getOrDefault(pageId + "/" + next, Map.of()));
        error = ""; selectionRevision = documentRevision;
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
            formDrafts.put(source().id() + "/" + inspector, new HashMap<>(values));
            values.clear(); ClientMapEditorState.cartographyPage(id); tools.selection.id = null; inspector = Inspector.PAGE;
            values.putAll(formDrafts.getOrDefault(id + "/" + inspector, Map.of())); showPages = false; showInspector = true;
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
    private static boolean color(String text) { return MapColorPickerScreen.valid(text); }
    private void checked(Runnable action) {
        try { action.run(); error = ""; }
        catch (VeiledOperationException failure) { error = failure.messages().getFirst().getString(); }
        catch (IllegalArgumentException failure) { error = failure.getMessage() == null ? Component.translatable("screen.veiled.cartography.invalid_input").getString() : failure.getMessage(); }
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
                field("screen.veiled.cartography.color", Integer.toHexString(tools.color), 9, MapCanvasEditorScreen::color);
                action("screen.veiled.cartography.pick_color", () -> minecraft.gui.setScreen(new MapColorPickerScreen(this, tools.color, selected -> {
                    tools.color = selected; values.put("screen.veiled.cartography.color", "#%06X".formatted(selected & 0xFFFFFF));
                })));
                action("screen.veiled.cartography.eyedropper", () -> { eyedropper = true; });
                action("screen.veiled.cartography.apply", () -> checked(() -> {
                    if (!color(value("color"))) throw new IllegalArgumentException();
                    tools.color = MapColorPickerScreen.parse(value("color"));
                }));
                worldBrushInspector();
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
        field("screen.veiled.cartography.page_width", Integer.toString(page.width()), 4, text -> integer(text) && Integer.parseInt(text) > 0 && Integer.parseInt(text) <= CartographyLimits.PAGE_DIMENSION);
        field("screen.veiled.cartography.page_height", Integer.toString(page.height()), 4, text -> integer(text) && Integer.parseInt(text) > 0 && Integer.parseInt(text) <= CartographyLimits.PAGE_DIMENSION);
        if (creating) {
            field("screen.veiled.cartography.origin_x", Double.toString(minecraft.player.getX()), 32, MapCanvasEditorScreen::finite);
            field("screen.veiled.cartography.origin_z", Double.toString(minecraft.player.getZ()), 32, MapCanvasEditorScreen::finite);
            field("screen.veiled.cartography.blocks_per_pixel", "1", 24, text -> finite(text) && Double.parseDouble(text) > 0);
            caption(Component.translatable("screen.veiled.cartography.origin_center").getString());
        }
        action(creating ? "screen.veiled.cartography.add_page" : "screen.veiled.cartography.rename_page", () -> checked(() -> {
            if (value("page_name").isBlank()) throw new IllegalArgumentException();
            String id = creating ? UUID.randomUUID().toString() : page.id();
            double scale = creating ? 1 / decimal("blocks_per_pixel") : 1;
            if (!Double.isFinite(scale) || scale <= 0) throw new IllegalArgumentException("Blocks per pixel must be positive");
            var projection = creating ? new MapProjection(decimal("origin_x"), decimal("origin_z"), number("page_width") / 2.0, number("page_height") / 2.0, scale, scale) : page.projection();
            if (commit(creating ? new MapEditorAction.AddPage(id, value("page_name"), number("page_width"), number("page_height"), projection) : new MapEditorAction.RenamePage(id, value("page_name")))) {
                values.clear(); if (creating) newPageId = id;
            }
        }));
        if (creating) return;
        action("screen.veiled.cartography.dimensions", () -> checked(() -> commit(new MapEditorAction.SetPageDimensions(page.id(), number("page_width"), number("page_height")))));
        caption(Component.translatable("screen.veiled.cartography.resize_warning").getString());
        action("screen.veiled.cartography.crop", () -> checked(() -> confirmResize(MapEditorAction.SetPageDimensions.Mode.CROP)));
        action("screen.veiled.cartography.resample", () -> checked(() -> confirmResize(MapEditorAction.SetPageDimensions.Mode.RESAMPLE)));
        action("screen.veiled.cartography.copy_drawing", () -> { chooseCopy = true; showPages = true; showInspector = false; rebuildWidgets(); });
        action("screen.veiled.cartography.remove_page", () -> confirm("screen.veiled.cartography.remove_page", new MapEditorAction.RemovePage(page.id())));
    }

    private void confirmResize(MapEditorAction.SetPageDimensions.Mode mode) {
        var page = source();
        var action = new MapEditorAction.SetPageDimensions(page.id(), number("page_width"), number("page_height"), mode);
        var resized = CartographyEdits.resize(ClientMapEditorState.cartography(), action).page(page.id());
        var summary = Component.translatable("screen.veiled.cartography.resize_summary", page.width(), page.height(), resized.width(), resized.height(),
            paintedCells(page.drawing().pixels()), paintedCells(resized.drawing().pixels()), page.drawing().elements().size(), resized.drawing().elements().size(), page.hotspots().size(), resized.hotspots().size());
        minecraft.gui.setScreen(new ConfirmScreen(confirmed -> {
            if (confirmed) commit(action); minecraft.gui.setScreen(this);
        }, Component.translatable(mode == MapEditorAction.SetPageDimensions.Mode.CROP ? "screen.veiled.cartography.crop" : "screen.veiled.cartography.resample"), summary) {
            @Override public boolean isPauseScreen() { return false; }
        });
    }
    private static long paintedCells(PixelLayer pixels) {
        return pixels.tiles().stream().mapToLong(tile -> Arrays.stream(tile.decode()).filter(color -> color != 0).count()).sum();
    }

    private void worldBrushInspector() {
        field("screen.veiled.cartography.brush_diameter", Integer.toString(tools.diameter), 2, text -> integer(text) && Integer.parseInt(text) >= 1 && Integer.parseInt(text) <= 16);
        action("screen.veiled.cartography.apply_brush", () -> checked(() -> {
            int diameter = number("brush_diameter");
            if (diameter < 1 || diameter > 16) throw new IllegalArgumentException("Brush diameter must be between 1 and 16");
            tools.diameter = diameter;
        }));
        var state = net.methanium.veiled.client.ClientWorldBrushState.get();
        if (state != null) {
            caption(Component.translatable("screen.veiled.cartography.brush_paused", state.pageId(), state.cells()).getString());
            for (var command : MapEditorAction.ControlWorldBrush.Command.values()) {
                if (command == MapEditorAction.ControlWorldBrush.Command.CLOSE && !state.outline()) continue;
                action("screen.veiled.cartography.brush_" + command.name().toLowerCase(Locale.ROOT), () -> {
                    if (commit(new MapEditorAction.ControlWorldBrush(command)) && command == MapEditorAction.ControlWorldBrush.Command.CONTINUE) minecraft.gui.setScreen(null);
                });
            }
            return;
        }
        action(brushOutline ? "screen.veiled.cartography.brush_outline" : "screen.veiled.cartography.brush_freehand", () -> { brushOutline = !brushOutline; rebuildWidgets(); });
        action(brushRestrictY ? "screen.veiled.cartography.brush_floor_on" : "screen.veiled.cartography.brush_floor_off", () -> { brushRestrictY = !brushRestrictY; rebuildWidgets(); });
        if (brushRestrictY) {
            int y = minecraft.player == null ? 0 : minecraft.player.blockPosition().getY();
            field("screen.veiled.cartography.min_y", Integer.toString(y - 2), 11, MapCanvasEditorScreen::integer);
            field("screen.veiled.cartography.max_y", Integer.toString(y + 2), 11, MapCanvasEditorScreen::integer);
        }
        action("screen.veiled.cartography.brush_start", () -> checked(() -> {
            if (commit(new MapEditorAction.StartWorldBrush(source().id(), tools.color, number("brush_diameter"), brushOutline, brushRestrictY,
                brushRestrictY ? number("min_y") : Integer.MIN_VALUE, brushRestrictY ? number("max_y") : Integer.MAX_VALUE))) minecraft.gui.setScreen(null);
        }));
    }
    private void labelInspector() {
        var selected = tools.selection.element(source());
        var label = selected instanceof MapElement.Label existing ? existing : null;
        field("screen.veiled.cartography.text", label == null ? "" : label.text(), CartographyLimits.LABEL_LENGTH, text -> !text.isBlank());
        field("screen.veiled.cartography.color", Integer.toHexString(label == null ? tools.color : label.color()), 9, MapCanvasEditorScreen::color);
        action("screen.veiled.cartography.apply", () -> checked(() -> {
            if (selectionRevision != documentRevision) throw CartographyValidator.invalid("stale");
            if (value("text").isBlank() || !color(value("color"))) throw new IllegalArgumentException();
            var replacement = new MapElement.Label(label == null ? UUID.randomUUID().toString() : label.id(), label == null ? labelPosition : label.position(),
                value("text"), MapColorPickerScreen.parse(value("color")));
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
        var page = source(); var player = minecraft.player;
        var projection = page.projection();
        if (player != null) {
            var point = projection.project(player.getX(), player.getZ());
            caption("X/Z %.1f, %.1f".formatted(player.getX(), player.getZ()));
            caption("Pixel %.1f, %.1f".formatted(point.x(), point.y()));
            caption(Component.translatable(CartographyValidator.inside(page, point) ? "screen.veiled.cartography.position_inside" : "screen.veiled.cartography.position_outside").getString());
            action("screen.veiled.cartography.center_marker", () -> {
                var marker = MapPlayerMarker.of(page, player.getX(), player.getY(), player.getZ(), player.getYRot());
                var bounds = layout.canvas(); transform = transform.center(marker.position(), (bounds.left() + bounds.right()) / 2.0, (bounds.top() + bounds.bottom()) / 2.0);
            });
            action("screen.veiled.cartography.center_origin", () -> checked(() -> commit(new MapEditorAction.SetPageProjection(page.id(),
                new MapProjection(player.getX(), player.getZ(), page.width() / 2.0, page.height() / 2.0,
                    projection.scaleX(), projection.scaleY(), projection.shearX(), projection.shearY())))));
        }
        field("screen.veiled.cartography.blocks_per_pixel", Double.toString(1 / Math.hypot(projection.scaleX(), projection.shearY())), 24,
            text -> finite(text) && Double.parseDouble(text) > 0);
        values.putIfAbsent("screen.veiled.cartography.orientation", Integer.toString(Math.floorMod((int) Math.round(Math.toDegrees(Math.atan2(projection.shearY(), projection.scaleX())) / 90) * 90, 360)));
        String direction = switch (number("orientation")) { case 90 -> "west"; case 180 -> "south"; case 270 -> "east"; default -> "north"; };
        action("screen.veiled.cartography." + direction + "_up", () -> {
            values.put("screen.veiled.cartography.orientation", Integer.toString((number("orientation") + 90) % 360)); rebuildWidgets();
        });
        action("screen.veiled.cartography.apply_scale", () -> checked(() -> {
            double blocks = decimal("blocks_per_pixel"), angle = Math.toRadians(number("orientation"));
            if (!Double.isFinite(blocks) || blocks <= 0) throw new IllegalArgumentException();
            var next = new MapProjection(projection.originX(), projection.originZ(), projection.offsetX(), projection.offsetY(),
                Math.cos(angle) / blocks, Math.cos(angle) / blocks, -Math.sin(angle) / blocks, Math.sin(angle) / blocks);
            CartographyValidator.requireValidProjection(next); commit(new MapEditorAction.SetPageProjection(page.id(), next));
        }));
        action(advancedCalibration ? "screen.veiled.cartography.calibration_affine" : "screen.veiled.cartography.calibration_two", () -> {
            advancedCalibration = !advancedCalibration; calibrationWorld.clear(); calibrationMap.clear(); calibrating = false; rebuildWidgets();
        });
        caption(Component.translatable("screen.veiled.cartography.calibration_pairs", calibrationWorld.size(), advancedCalibration ? 3 : 2).getString());
        action("screen.veiled.cartography.use_position", this::captureAnchor);
        if (!calibrationWorld.isEmpty()) {
            action("screen.veiled.cartography.walk_calibration", () -> minecraft.gui.setScreen(null));
            action("gui.cancel", () -> { calibrationWorld.clear(); calibrationMap.clear(); calibrating = false; rebuildWidgets(); });
        }
        if (calibrating) caption(Component.translatable("screen.veiled.cartography.click_calibration").getString());
        if (!advancedCalibration) return;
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
        if (worlds.size() == (advancedCalibration ? 3 : 2)) {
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
        var pos = minecraft.player.blockPosition();
        int[] coordinates = region == null ? new int[] {pos.getX(), pos.getY() - 2, pos.getZ(), pos.getX() + 16, pos.getY() + 3, pos.getZ() + 16}
            : new int[] {region.minX(), region.minY(), region.minZ(), region.maxX(), region.maxY(), region.maxZ()};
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
        field("screen.veiled.cartography.footprint", region == null ? "" : formatVertices(region.footprint()), 2048, text -> {
            try { return text.isBlank() || !parseVertices(text).isEmpty(); } catch (IllegalArgumentException failure) { return false; }
        });
        action("screen.veiled.cartography.apply", () -> checked(() -> {
            String id = region == null ? UUID.randomUUID().toString() : region.id();
            var replacement = new MapWorldRegion(id, value("region_name"), number("min_x"), number("min_y"), number("min_z"), number("max_x"), number("max_y"), number("max_z"), number("priority"), parseVertices(value("footprint")));
            if (!CartographyValidator.validRegion(replacement)) throw new IllegalArgumentException();
            var regions = new ArrayList<>(page.worldRegions());
            regions.removeIf(candidate -> candidate.id().equals(id)); regions.add(replacement);
            if (commit(new MapEditorAction.SetPageWorldRegions(page.id(), regions))) regionId = id;
        }));
        if (region != null) {
            action("screen.veiled.cartography.delete", () -> commit(new MapEditorAction.SetPageWorldRegions(page.id(), page.worldRegions().stream().filter(candidate -> !candidate.id().equals(region.id())).toList())));
            action("screen.veiled.cartography.use_gameplay_area", () -> confirm("screen.veiled.cartography.use_gameplay_area", new MapEditorAction.SetPlayArea(region.footprint().isEmpty()
                ? new net.methanium.veiled.map.RectangleArea(region.minX(), region.minZ(), region.maxX(), region.maxZ()) : new net.methanium.veiled.map.PolygonArea(region.footprint()))));
        }
        for (var candidate : page.worldRegions()) actionLiteral(candidate.name(), () -> { regionId = candidate.id(); values.clear(); inspectorScroll = 0; rebuildWidgets(); });
    }
    private static List<MapPoint> parseVertices(String text) {
        if (text.isBlank()) return List.of();
        var vertices = new ArrayList<MapPoint>();
        for (String pair : text.split(";")) {
            String[] coordinates = pair.trim().split(",");
            if (coordinates.length != 2) throw new IllegalArgumentException("Enter X,Z pairs separated by semicolons");
            vertices.add(new MapPoint(Double.parseDouble(coordinates[0].trim()), Double.parseDouble(coordinates[1].trim())));
        }
        return new net.methanium.veiled.map.PolygonArea(vertices).vertices();
    }
    private static String formatVertices(List<MapPoint> vertices) {
        return vertices.stream().map(p -> p.x() + "," + p.y()).collect(java.util.stream.Collectors.joining("; "));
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
    @Override public boolean keyPressed(net.minecraft.client.input.KeyEvent event) {
        if (getFocused() instanceof EditBox) return super.keyPressed(event);
        if (event.hasControlDown()) {
            if (event.key() == InputConstants.KEY_Z) { commit(event.hasShiftDown() ? new MapEditorAction.Redo() : new MapEditorAction.Undo()); return true; }
            if (event.key() == InputConstants.KEY_Y) { commit(new MapEditorAction.Redo()); return true; }
        }
        if (event.isEscape() && (calibrating || eyedropper || !tools.pixels().isEmpty() || !tools.polygon.isEmpty())) {
            cancelGesture(); calibrating = eyedropper = false; rebuildWidgets(); return true;
        }
        if (event.key() == InputConstants.KEY_DELETE && tools.selection.id != null) { deleteSelection(); return true; }
        if (event.key() == InputConstants.KEY_I) { eyedropper = true; return true; }
        Tool next = switch (event.key()) {
            case InputConstants.KEY_P -> Tool.DRAW; case InputConstants.KEY_E -> Tool.ERASER;
            case InputConstants.KEY_L -> Tool.LINE; case InputConstants.KEY_F -> Tool.FILL;
            case InputConstants.KEY_T -> Tool.TEXT; case InputConstants.KEY_S -> Tool.SELECT;
            default -> null;
        };
        if (next != null) { cancelGesture(); tools.selectTool(next); setInspector(Inspector.DRAWING); return true; }
        return super.keyPressed(event);
    }
    @Override public void tick() {
        super.tick(); var view = ClientMapEditorState.view(); if (view == null) return;
        var brush = net.methanium.veiled.client.ClientWorldBrushState.get();
        if (brush != seenBrush) {
            if ((brush == null) != (seenBrush == null)) rebuildPages = true;
            seenBrush = brush;
            if (brush != null && brush.recording()) commit(new MapEditorAction.ControlWorldBrush(MapEditorAction.ControlWorldBrush.Command.PAUSE));
        }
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
        if (eyedropper) {
            int sampled = page().drawing().pixels().sample((int) point.x(), (int) point.y());
            if (sampled != 0) { tools.color = sampled; values.put("screen.veiled.cartography.color", "#%06X".formatted(sampled & 0xFFFFFF)); }
            eyedropper = false; rebuildWidgets(); return true;
        }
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
                if (failure != null) { error = Component.translatable("screen.veiled.cartography.fill_too_large").getString(); return; }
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
        // A document can finish loading after init but before the next screen tick.
        if (configured) syncTransform();
        graphics.fill(0, 0, width, 80, 0xD0181D19);
        graphics.fill(0, height - 24, width, height, 0xD0181D19);
        for (var bounds : new UiRect[] {layout.pages(), layout.inspector()}) if (bounds != null)
            graphics.fill(bounds.left(), bounds.top(), bounds.right(), bounds.bottom(), 0xE01C211D);
        if (configured && page() != null && transform != null) {
            var bounds = layout.canvas();
            paper.extract(graphics, bounds, Objects.hash(editorSession, page().id()), false, false);
            var page = page();
            if (inspector == Inspector.PROJECTION && advancedCalibration && !calibrating) {
                try { page = CartographyEdits.projection(page, manualProjection()); }
                catch (IllegalArgumentException | VeiledOperationException ignored) { }
            }
            List<PixelSpan> spans = tools.pixels(); var pending = CartographyEditClient.pixelPreview();
            var brush = net.methanium.veiled.client.ClientWorldBrushState.get();
            if (spans.isEmpty() && brush != null && brush.pageId().equals(page.id())) spans = brush.preview();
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
                    value("text"), MapColorPickerScreen.parse(value("color")));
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
        if (error.isEmpty() && inspector == Inspector.PROJECTION && page() != null && minecraft.player != null) {
            var player = minecraft.player; var projected = page().projection().project(player.getX(), player.getZ());
            status = "%s | X/Z %.1f, %.1f | pixel %.1f, %.1f | %s".formatted(page().displayName(), player.getX(), player.getZ(), projected.x(), projected.y(),
                Component.translatable(CartographyValidator.inside(page(), projected) ? "screen.veiled.cartography.position_inside" : "screen.veiled.cartography.position_outside").getString());
        }
        graphics.text(font, font.plainSubstrByWidth(status, width - 12), 6, height - 18, 0xFFDCCDA7, false);
    }
    private void renderRegions(GuiGraphicsExtractor graphics, MapPage page, UiRect bounds) {
        graphics.enableScissor(bounds.left(), bounds.top(), bounds.right(), bounds.bottom());
        for (var region : page.worldRegions()) {
            var projection = page.projection();
            MapCanvasRenderer.outline(graphics, transform, region.outline().stream().map(p -> projection.project(p.x(), p.y())).toList(), region.id().equals(regionId) ? 0xFFE46820 : 0xAA367FA0, true);
        }
        graphics.disableScissor();
    }
    @Override public void onClose() { cancelGesture(); super.onClose(); }
}
