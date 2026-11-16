package net.methanium.veiled.client.screen;

import java.util.ArrayList;
import java.util.List;

import net.methanium.veiled.client.ClientMapEditorState;
import net.methanium.veiled.client.MapEditorTools;
import net.methanium.veiled.map.EditorTarget;
import net.methanium.veiled.map.EditorTargetKind;
import net.methanium.veiled.map.MapEditorAction;
import net.methanium.veiled.network.view.MapEditorRegionView;
import net.methanium.veiled.network.view.MapEditorView;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class MapEditorScreen extends Screen {
    record Choice(EditorTarget target, Component label, MapEditorRegionView region) {}
    private final MapEditorFields fields = new MapEditorFields();
    private EditBox radius;
    private EditBox verticalTolerance;
    private EditBox playAreaRadius;
    private EditBox minimumY;
    private EditBox maximumY;
    private Button applyVertical;
    private EditBox displayName;
    private long revision;
    private boolean panoramaBusy;
    private java.util.UUID sessionId;
    private String settingQuery = "";
    private EditBox settingSearch;
    private final VerticalScrollState scroll = new VerticalScrollState();
    private int contentHeight;
    private Component selectedLabel;
    private Component headerLabel;
    private Component radiusError;
    private Component toleranceError;
    private Component playAreaError;
    private record FieldLabel(Component text, int x, int y) {}
    private final List<FieldLabel> labels = new ArrayList<>();
    private MapEditorTab activeTab = MapEditorTab.LOCATIONS;
    private MapEditorLayout layout;
    private final List<net.minecraft.client.gui.components.AbstractWidget> contentWidgets = new ArrayList<>();

    public MapEditorScreen() {
        super(Component.translatable("screen.veiled.map_editor.title"));
    }

    public boolean hasPendingLocalChanges() { return fields.hasPending(); }
    public boolean hasLocalConflicts() { return !fields.conflicts().isEmpty(); }

    List<Choice> choices() {
        MapEditorView view = ClientMapEditorState.view();
        if (view == null) return List.of();
        var values = new ArrayList<Choice>();
        values.add(new Choice(EditorTarget.daySpawn(), Component.translatable("screen.veiled.map_editor.day_spawn"), view.daySpawn()));
        if (view.kind() == net.methanium.veiled.map.MapKind.LOBBY) return List.copyOf(values);
        values.add(new Choice(EditorTarget.meetingArea(), Component.translatable("screen.veiled.map_editor.meeting_area"), view.meetingArea()));
        for (var slot : view.slots()) {
            values.add(new Choice(new EditorTarget(EditorTargetKind.HOUSE, slot.index()),
                Component.translatable("screen.veiled.map_editor.house", slot.index() + 1), slot.house()));
            values.add(new Choice(new EditorTarget(EditorTargetKind.SEAT, slot.index()),
                Component.translatable("screen.veiled.map_editor.seat", slot.index() + 1), slot.seat()));
        }
        for (int index = 0; index < view.executionPositions().size(); index++) {
            values.add(new Choice(new EditorTarget(EditorTargetKind.EXECUTION, index),
                Component.translatable("screen.veiled.map_editor.execution", index + 1), view.executionPositions().get(index)));
        }
        return List.copyOf(values);
    }

    @Override
    protected void init() {
        MapEditorView view = ClientMapEditorState.view();
        List<Choice> choices = choices();
        if (view == null || choices.isEmpty()) { onClose(); return; }
        if (sessionId != null && !sessionId.equals(view.sessionId())) {
            minecraft.gui.setScreen(ClientMapEditorState.panel());
            return;
        }
        sessionId = view.sessionId();
        if (view.kind() == net.methanium.veiled.map.MapKind.LOBBY && activeTab == MapEditorTab.ORDERING) activeTab = MapEditorTab.LOCATIONS;
        revision = view.viewRevision();
        panoramaBusy=net.methanium.veiled.client.panorama.ClientPanoramas.busy();
        int index = 0;
        EditorTarget selectedTarget = ClientMapEditorState.selectedTarget();
        for (int i = 0; i < choices.size(); i++) {
            if (choices.get(i).target().equals(selectedTarget)) { index = i; break; }
        }
        Choice selected = choices.get(index);
        ClientMapEditorState.select(selected.target());
        selectedLabel = Component.translatable("screen.veiled.map_editor.editing", selected.label());
        labels.clear();
        fields.begin();
        int x = width / 2 - 150;
        radius = verticalTolerance = playAreaRadius = minimumY = maximumY = displayName = null;
        settingSearch = null;
        applyVertical = null;
        layout = MapEditorLayout.calculate(width, height);
        reconcileFields(view);
        buildHeader(view);
        buildTabNavigation();
        int start = layout.content().top() - scroll.offset();
        int firstContent = children().size();
        int y = buildActiveTab(view, selected, x, buildConflicts(x, start));
        contentHeight = y - start;
        contentWidgets.clear();
        for (int i = firstContent; i < children().size(); i++) {
            if (children().get(i) instanceof net.minecraft.client.gui.components.AbstractWidget widget) contentWidgets.add(widget);
        }
        buildFooter(view, x);
        int offset = scroll.offset();
        scroll.clamp(contentHeight, layout.content().height());
        if (scroll.offset() != offset) { clearWidgets(); init(); return; }
        for (var widget : contentWidgets)
            widget.visible = widget.getY() >= layout.content().top() && widget.getY() + widget.getHeight() <= layout.content().bottom();
        if (view.saving()) for (var widget : contentWidgets) widget.active = false;
        EditBox focused = fields.focusedBox();
        if (focused != null && focused.visible) setFocused(focused);
    }

    private void buildHeader(MapEditorView view) {
        headerLabel = Component.translatable("hud.veiled.map_editor.revision", view.displayName(), view.draftRevision(),
            Component.translatable(view.dirty() ? "hud.veiled.map_editor.unsaved" : "hud.veiled.map_editor.saved"));
    }

    private void buildTabNavigation() {
        int columns = width < 480 ? 4 : MapEditorTab.values().length;
        int tabWidth = layout.tabs().width() / columns;
        for (var tab : MapEditorTab.values()) {
            if (tab == MapEditorTab.ORDERING && ClientMapEditorState.view().kind() == net.methanium.veiled.map.MapKind.LOBBY) continue;
            var button = addRenderableWidget(Button.builder(Component.translatable(tab.translationKey()), ignored -> selectTab(tab))
                .bounds(layout.tabs().left() + tab.ordinal() % columns * tabWidth,
                    layout.tabs().top() + tab.ordinal() / columns * 24, tabWidth - 3, 20).build());
            button.active = tab != activeTab;
        }
    }

    private int buildActiveTab(MapEditorView view, Choice selected, int x, int y) {
        return switch (activeTab) {
            case LOCATIONS -> buildOverlays(x, buildLocationActions(selected, x,
                buildLocationFields(selected, x, buildLocationNavigation(view, selected, x, y))));
            case PLAY_AREA -> buildPlayAreaTab(view, x, buildAcoustic(x, y));
            case RULES -> buildRulesTab(view, x, y);
            case ORDERING -> buildOrderingTab(view, selected, x, y);
            case CARTOGRAPHY -> buildCartographyTab(view, x, y);
            case VALIDATION -> buildValidationTab(view, x, y);
            case SAVE -> buildSaveTab(view, x, y);
        };
    }

    private int buildCartographyTab(MapEditorView view, int x, int y) {
        labels.add(new FieldLabel(Component.translatable(view.cartography().configured()
            ? "screen.veiled.cartography.configured" : "screen.veiled.map.no_map"), x, y));
        y += 18;
        if (view.cartography().configured()) {
            labels.add(new FieldLabel(Component.translatable("screen.veiled.cartography.page_count", view.cartography().pages().size()), x, y));
            y += 18;
        }
        addRenderableWidget(Button.builder(Component.translatable(view.cartography().configured()
            ? "screen.veiled.cartography.open_editor" : "screen.veiled.cartography.create"), ignored ->
                minecraft.gui.setScreen(ClientMapEditorState.cartographyPanel(this))).bounds(x, y, 300, 20).build());
        y+=26;
        addRenderableWidget(Button.builder(Component.translatable(view.panorama()==null?"panorama.veiled.capture":"panorama.veiled.retake"),ignored -> {
            net.methanium.veiled.client.panorama.ClientPanoramas.edit(net.methanium.veiled.network.payload.setup.PanoramaProtocol.Action.BEGIN,minecraft.player.getYRot());
            minecraft.gui.setScreen(new net.methanium.veiled.client.panorama.PanoramaCaptureScreen(this));
        }).bounds(x,y,300,20).build()).active=!net.methanium.veiled.client.panorama.ClientPanoramas.busy();y+=26;
        addRenderableWidget(Button.builder(Component.translatable("panorama.veiled.preview"),ignored -> minecraft.gui.setScreen(
            new net.methanium.veiled.client.panorama.PanoramaPreviewScreen(this,view.panorama(),true))).bounds(x,y,145,20).build()).active=view.panorama()!=null;
        addRenderableWidget(Button.builder(Component.translatable("panorama.veiled.remove"),ignored ->
            net.methanium.veiled.client.panorama.ClientPanoramas.edit(net.methanium.veiled.network.payload.setup.PanoramaProtocol.Action.REMOVE,0))
            .bounds(x+155,y,145,20).build()).active=view.panorama()!=null && !net.methanium.veiled.client.panorama.ClientPanoramas.busy();
        return y+26;
    }

    private int buildLocationNavigation(MapEditorView view, Choice selected, int x, int y) {
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.spatial.editor"), ignored ->
            minecraft.gui.setScreen(new MapEditorSpatialScreen(this, null))).bounds(x, y, 300, 20).build());
        y += 26;
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.select_marker"), button ->
            minecraft.gui.setScreen(new MapEditorMarkerScreen(this))).bounds(x, y, 145, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.overview"), button ->
            minecraft.gui.setScreen(new MapOverviewScreen(this))).bounds(x + 155, y, 145, 20).build());
        y += 26;
        if (view.cartography().configured() && selected.region() != null) {
            addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.show_in_cartography"), ignored -> {
                var editor = ClientMapEditorState.cartographyPanel(this);
                editor.focusWorldTarget(selected.target());
                minecraft.gui.setScreen(editor);
            }).bounds(x, y, 300, 20).build());
            y += 26;
        }
        return y;
    }

    private int buildAcoustic(int x, int y) {
        Button inspectAcoustic = addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.inspect_acoustic"), button ->
            MapEditorTools.send(new MapEditorAction.InspectAcoustic())).bounds(x, y, 300, 20).build());
        inspectAcoustic.setTooltip(net.minecraft.client.gui.components.Tooltip.create(
            Component.translatable("tooltip.veiled.map_editor.inspect_acoustic")));
        y += 26;
        return y;
    }

    private int buildRulesTab(MapEditorView view, int x, int y) {
        labels.add(new FieldLabel(Component.translatable("screen.veiled.map_editor.display_name"), x, y));
        y += 12;
        displayName = new EditBox(font, x, y, 145, 20, Component.translatable("screen.veiled.map_editor.display_name"));
        displayName.setMaxLength(256);
        fields.bind("name", displayName, view.displayName());
        addRenderableWidget(displayName);
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.set_display_name"), button ->
            applyField("name", new MapEditorAction.SetDisplayName(displayName.getValue()))).bounds(x + 155, y, 145, 20).build());
        y += 26;
        if (view.kind() == net.methanium.veiled.map.MapKind.LOBBY) return y;
        settingSearch = new EditBox(font, x, y, 300, 20, Component.translatable("screen.veiled.settings.search"));
        settingSearch.setHint(Component.translatable("screen.veiled.settings.search"));
        settingSearch.setValue(settingQuery);
        addRenderableWidget(settingSearch);
        settingSearch.setResponder(value -> {
            settingQuery = value;
            int cursor = settingSearch.getCursorPosition();
            scroll.reset(); refresh();
            setFocused(settingSearch);
            settingSearch.setCursorPosition(Math.min(cursor, value.length()));
        });
        y += 26;
        String normalized = settingQuery.toLowerCase(java.util.Locale.ROOT);
        for (var setting : net.methanium.veiled.config.GameSettingCatalog.all()) {
            var name = Component.translatable(GameSettingText.labelKey(setting));
            if (!setting.id().toLowerCase(java.util.Locale.ROOT).contains(normalized)
                    && !name.getString().toLowerCase(java.util.Locale.ROOT).contains(normalized)) continue;
            String key = "setting:" + setting.id();
            String saved = view.gameDefaults().getOrDefault(setting.id(), "");
            labels.add(new FieldLabel(name, x, y));
            y += font.split(name, 300).size() * font.lineHeight + 3;
            var editor = GameSettingWidgetFactory.create(setting, fields.value(key, saved), x, y, 180,
                value -> fields.edit(key, value, saved));
            addRenderableWidget(editor.widget());
            if (editor.widget() instanceof EditBox box) fields.bind(key, box, saved);
            addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.set_game_default"), ignored -> {
                if (editor.valid()) applyField(key, new MapEditorAction.SetGameDefault(setting.id(), editor.value()));
                else net.methanium.veiled.client.hud.ClientUiState.showError("map_editor_setting", title,
                    Component.translatable("screen.veiled.game_settings.invalid_setting_value", name, editor.value()), List.of());
            }).bounds(x + 186, y, 114, 20).build());
            y += 26;
            if (setting.type() == net.methanium.veiled.config.GameSettingType.TICKS) {
                var hint = Component.translatable("screen.veiled.game_settings.duration_hint");
                labels.add(new FieldLabel(hint, x, y));
                y += font.split(hint, 300).size() * font.lineHeight + 5;
            }
        }
        return y;
    }

    private int buildLocationFields(Choice selected, int x, int y) {
        Component position = selected.region() == null ? Component.translatable("screen.veiled.map_editor.missing")
            : Component.literal("%.1f, %.1f, %.1f".formatted(selected.region().x(), selected.region().y(), selected.region().z()));
        labels.add(new FieldLabel(selected.label().copy().append(": ").append(position), x, y));
        y += font.split(selected.label().copy().append(": ").append(position), 300).size() * font.lineHeight + 6;
        labels.add(new FieldLabel(Component.translatable("screen.veiled.map_editor.radius"), x, y));
        labels.add(new FieldLabel(Component.translatable("screen.veiled.map_editor.vertical_tolerance"), x + 155, y));
        y += 12;
        radius = new EditBox(font, x, y, 145, 20, Component.translatable("screen.veiled.map_editor.radius"));
        fields.bind("radius:" + selected.target(), radius, Double.toString(selected.region() == null ? 1.5 : selected.region().radius()));
        addRenderableWidget(radius);
        verticalTolerance = new EditBox(font, x + 155, y, 145, 20,
            Component.translatable("screen.veiled.map_editor.vertical_tolerance"));
        fields.bind("tolerance:" + selected.target(), verticalTolerance, Double.toString(selected.region() == null
            ? net.methanium.veiled.map.PositionRegion.DEFAULT_VERTICAL_TOLERANCE : selected.region().verticalTolerance()));
        addRenderableWidget(verticalTolerance);
        y += 26;
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.apply_radius"), button -> {
            Double value = parse(radius.getValue());
            radiusError = value == null || value < 0.1 ? Component.translatable("screen.veiled.map_editor.radius_invalid") : null;
            if (radiusError == null) applyField("radius:" + selected.target(), new MapEditorAction.Resize(selected.target(), value));
        }).bounds(x, y, 145, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.apply_vertical_tolerance"), button -> {
            Double value = parse(verticalTolerance.getValue());
            toleranceError = value == null || value <= 0 ? Component.translatable("screen.veiled.map_editor.vertical_tolerance_invalid") : null;
            if (toleranceError == null) applyField("tolerance:" + selected.target(), new MapEditorAction.SetVerticalTolerance(selected.target(), value));
        }).bounds(x + 155, y, 145, 20).build());
        y += 26 + Math.max(errorHeight("screen.veiled.map_editor.radius_invalid", 145),
            errorHeight("screen.veiled.map_editor.vertical_tolerance_invalid", 145));
        return y;
    }

    private int buildPlayAreaTab(MapEditorView view, int x, int y) {
        if (view.playArea() != null) {
            var area = view.playArea();
            var summary = Component.translatable("screen.veiled.map_editor.area_summary", area.centerX(), area.centerZ(), area.radius());
            labels.add(new FieldLabel(summary, x, y));
            y += font.split(summary, 300).size() * font.lineHeight + 6;
        }
        if (view.verticalBounds() != null) {
            var summary = Component.translatable("hud.veiled.map_editor.vertical_bounds", view.verticalBounds().minY(), view.verticalBounds().maxY());
            labels.add(new FieldLabel(summary, x, y));
            y += font.split(summary, 300).size() * font.lineHeight + 6;
        }
        labels.add(new FieldLabel(Component.translatable("screen.veiled.map_editor.play_area_radius"), x, y));
        y += 12;
        playAreaRadius = new EditBox(font, x, y, 145, 20, Component.translatable("screen.veiled.map_editor.play_area_radius"));
        fields.bind("area", playAreaRadius, Double.toString(view.playArea() == null ? 16 : view.playArea().radius()));
        boolean circular = view.playArea() == null || view.playArea().shape() instanceof net.methanium.veiled.map.CircularPlayArea;
        playAreaRadius.setEditable(circular);
        addRenderableWidget(playAreaRadius);
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.set_play_area_radius"), button -> {
            Double value = parse(playAreaRadius.getValue());
            playAreaError = value == null || value < 0.1 ? Component.translatable("screen.veiled.map_editor.play_area_radius_invalid") : null;
            if (playAreaError == null) applyField("area", new MapEditorAction.SetPlayAreaRadius(value));
        }).bounds(x + 155, y, 145, 20).build()).active = circular;
        y += 26 + errorHeight("screen.veiled.map_editor.play_area_radius_invalid", 300);
        labels.add(new FieldLabel(Component.translatable("screen.veiled.map_editor.minimum_y"), x, y));
        labels.add(new FieldLabel(Component.translatable("screen.veiled.map_editor.maximum_y"), x + 155, y));
        y += 12;
        minimumY = new EditBox(font, x, y, 145, 20, Component.translatable("screen.veiled.map_editor.minimum_y"));
        maximumY = new EditBox(font, x + 155, y, 145, 20, Component.translatable("screen.veiled.map_editor.maximum_y"));
        fields.bind("minY", minimumY, Integer.toString(view.verticalBounds() == null ? -10 : view.verticalBounds().minY()));
        fields.bind("maxY", maximumY, Integer.toString(view.verticalBounds() == null ? 10 : view.verticalBounds().maxY()));
        addRenderableWidget(minimumY);
        addRenderableWidget(maximumY);
        y += 26;
        applyVertical = addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.apply_vertical_bounds"), button -> {
            if (validVerticalBounds() && !fields.conflicted("minY") && !fields.conflicted("maxY")) MapEditorTools.send(new MapEditorAction.SetVerticalBounds(
                Integer.parseInt(minimumY.getValue()), Integer.parseInt(maximumY.getValue())));
        }).bounds(x, y, 300, 20).build());
        applyVertical.active = validVerticalBounds();
        y += 26 + errorHeight("screen.veiled.map_editor.vertical_bounds_invalid", 300);
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.set_play_area_center"), button ->
            MapEditorTools.send(new MapEditorAction.SetPlayAreaCenter())).bounds(x, y, 145, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.fit_vertical_bounds"), button ->
            MapEditorTools.send(new MapEditorAction.FitVerticalBounds())).bounds(x + 155, y, 145, 20).build());
        y += 26;
        return y;
    }

    private int buildLocationActions(Choice selected, int x, int y) {
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.place"), button ->
            MapEditorTools.send(new MapEditorAction.Place(selected.target()))).bounds(x, y, 145, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.clear"), button ->
            MapEditorTools.send(new MapEditorAction.Clear(selected.target()))).bounds(x + 155, y, 145, 20).build());
        y += 26;
        var teleport = addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.teleport"), button -> {
            MapEditorTools.send(new MapEditorAction.Goto(selected.target()));
            onClose();
        }).bounds(x, y, 145, 20).build());
        teleport.active = selected.region() != null;
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.rotate"), button -> {
            if (minecraft.player != null) MapEditorTools.send(new MapEditorAction.Rotate(selected.target(),
                minecraft.player.getYRot(), minecraft.player.getXRot()));
        }).bounds(x + 155, y, 145, 20).build());
        y += 26;
        addRenderableWidget(Button.builder(Component.translatable(ClientMapEditorState.pointing()
            ? "screen.veiled.map_editor.disable_pointing" : "screen.veiled.map_editor.enable_pointing"), button -> {
            ClientMapEditorState.togglePointing();
            button.setMessage(Component.translatable(ClientMapEditorState.pointing()
                ? "screen.veiled.map_editor.disable_pointing" : "screen.veiled.map_editor.enable_pointing"));
        }).bounds(x, y, 145, 20).build());
        return y + 26;
    }

    private int buildValidationTab(MapEditorView view, int x, int y) {
        var issues = view.issues().stream().sorted(java.util.Comparator.comparing(
            (net.methanium.veiled.network.view.MapEditorIssueView issue) -> issue.severity() != net.methanium.veiled.map.validation.IssueSeverity.ERROR)
            .thenComparing(net.methanium.veiled.network.view.MapEditorIssueView::category)).toList();
        if (issues.isEmpty()) {
            labels.add(new FieldLabel(Component.translatable("screen.veiled.map_editor.no_issues"), x, y));
            return y + 20;
        }
        String category = null;
        for (var issue : issues) {
            if (!issue.category().equals(category)) {
                category = issue.category();
                var heading = Component.translatable("screen.veiled.map_editor.issue_category", category);
                labels.add(new FieldLabel(heading, x, y));
                y += font.split(heading, 300).size() * font.lineHeight + 5;
            }
            var description = Component.translatable("screen.veiled.map_editor.issue_severity."
                + issue.severity().name().toLowerCase(java.util.Locale.ROOT)).append(": ")
                .append(net.methanium.veiled.client.MapEditorIssueText.message(issue));
            labels.add(new FieldLabel(description, x, y));
            y += font.split(description, 300).size() * font.lineHeight + 5;
            var location = issue.target() != null ? net.methanium.veiled.client.MapEditorTargetText.label(issue.target())
                : Component.literal(issue.path());
            labels.add(new FieldLabel(location, x, y));
            y += font.split(location, 300).size() * font.lineHeight + 4;
            addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.fix_issue"), ignored -> focusIssue(issue))
                .bounds(x, y, 145, 20).build());
            if (issue.target() != null && choices().stream().anyMatch(choice -> choice.target().equals(issue.target()) && choice.region() != null)) {
                addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.teleport"), ignored -> {
                    MapEditorTools.send(new MapEditorAction.Goto(issue.target())); onClose();
                }).bounds(x + 155, y, 145, 20).build());
            }
            y += 28;
        }
        return y;
    }

    private int buildOrderingTab(MapEditorView view, Choice selected, int x, int y) {
        for (var slot : view.slots()) {
            int index = slot.index();
            var target = new EditorTarget(EditorTargetKind.HOUSE, index);
            var label = Component.translatable("screen.veiled.map_editor.slot_pair", index + 1);
            addRenderableWidget(Button.builder(label, ignored -> { ClientMapEditorState.select(target); refresh(); })
                .bounds(x, y, 300, 20).build());
            y += 24;
            var up = addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.move_up"),
                ignored -> moveSlot(index, -1)).bounds(x, y, 72, 20).build());
            up.active = index > 0;
            var down = addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.move_down"),
                ignored -> moveSlot(index, 1)).bounds(x + 76, y, 72, 20).build());
            down.active = index + 1 < view.slots().size();
            addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.insert_slot"),
                ignored -> MapEditorTools.send(new MapEditorAction.InsertSlot(index))).bounds(x + 152, y, 72, 20).build());
            addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.remove_slot"),
                ignored -> confirmRemoval(target, false)).bounds(x + 228, y, 72, 20).build());
            y += 30;
        }
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.add_slot"), ignored ->
            MapEditorTools.send(new MapEditorAction.AddSlot())).bounds(x, y, 300, 20).build());
        y += 28;
        for (int index = 0; index < view.executionPositions().size(); index++) {
            var target = new EditorTarget(EditorTargetKind.EXECUTION, index);
            labels.add(new FieldLabel(Component.translatable("screen.veiled.map_editor.execution", index + 1), x, y + 5));
            addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.remove_execution"), ignored ->
                confirmRemoval(target, true)).bounds(x + 155, y, 145, 20).build());
            y += 26;
        }
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.add_execution"), ignored ->
            MapEditorTools.send(new MapEditorAction.AddExecution(1.5))).bounds(x, y, 300, 20).build());
        y += 26;
        return y;
    }

    private void moveSlot(int index, int delta) {
        var view = ClientMapEditorState.view();
        if (view == null || index + delta < 0 || index + delta >= view.slots().size()) return;
        // Clear the numerical target until the server publishes the new paired order.
        ClientMapEditorState.select(EditorTarget.daySpawn());
        MapEditorTools.send(new MapEditorAction.MoveSlot(index, index + delta));
    }

    private void buildFooter(MapEditorView view, int x) {
        int y = layout.footer().top();
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.close_panel"), ignored -> onClose())
            .bounds(x, y, 140, 20).build());
        Button undo = addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.undo"), button ->
            MapEditorTools.send(new MapEditorAction.Undo())).bounds(x + 145, y, 75, 20).build());
        undo.active = view.canUndo() && !view.saving();
        undo.setTooltip(net.minecraft.client.gui.components.Tooltip.create(
            Component.translatable("tooltip.veiled.map_editor.undo_author", view.undoAuthor())));
        Button redo = addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.redo"), button ->
            MapEditorTools.send(new MapEditorAction.Redo())).bounds(x + 225, y, 75, 20).build());
        redo.active = view.canRedo() && !view.saving();
    }

    private int buildOverlays(int x, int y) {
        labels.add(new FieldLabel(Component.translatable("screen.veiled.map_editor.overlays"), x, y));
        y += 16;
        List<String> overlays = List.of("houses", "seats", "execution", "meeting", "play-area", "issues", "order", "pairing", "day");
        for (int i = 0; i < overlays.size(); i++) {
            String name = overlays.get(i);
            addRenderableWidget(Button.builder(overlayLabel(name, ClientMapEditorState.overlay(name)), button -> {
                boolean enabled = !ClientMapEditorState.overlay(name);
                ClientMapEditorState.overlay(name, enabled);
                button.setMessage(overlayLabel(name, enabled));
            }).bounds(x + i % 2 * 153, y + i / 2 * 23, 147, 20).build())
                .setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.translatable(
                    "screen.veiled.map_editor.overlay_help." + name.replace('-', '_'))));
        }
        y += 5 * 23;
        return y;
    }

    private int buildSaveTab(MapEditorView view, int x, int y) {
        for (var status : List.of(
                Component.translatable("screen.veiled.map_editor.pending_count", fields.pendingCount()),
                Component.translatable(view.dirty() ? "hud.veiled.map_editor.unsaved" : "hud.veiled.map_editor.saved"),
                Component.translatable("screen.veiled.map_editor.publication_errors", view.issues().stream()
                    .filter(issue -> issue.severity() == net.methanium.veiled.map.validation.IssueSeverity.ERROR).count()))) {
            labels.add(new FieldLabel(status, x, y));
            y += font.split(status, 300).size() * font.lineHeight + 5;
        }
        for (String key : fields.pendingFieldKeys()) {
            addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.review_field", fieldName(key)),
                ignored -> showPendingField(key)).bounds(x, y, 194, 20).build());
            addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.discard_field"), ignored -> {
                fields.acceptServer(key); refresh();
            }).bounds(x + 200, y, 100, 20).build()).setTooltip(net.minecraft.client.gui.components.Tooltip.create(
                Component.translatable("screen.veiled.map_editor.discard_field_help", fieldName(key))));
            y += 24;
        }
        Button saveDraft = addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.save_draft"), button ->
            requestSave(new MapEditorAction.SaveDraft())).bounds(x, y, 147, 20).build());
        saveDraft.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.translatable("tooltip.veiled.map_editor.save_draft")));
        Button saveDraftExit = addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.save_draft_exit"), button ->
            requestSave(new MapEditorAction.SaveDraftAndExit())).bounds(x + 153, y, 147, 20).build());
        saveDraftExit.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.translatable("tooltip.veiled.map_editor.save_draft_exit")));
        y += 26;
        Button save = addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.save"), button ->
            requestSave(new MapEditorAction.Save())).bounds(x, y, 147, 20).build());
        save.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.translatable("tooltip.veiled.map_editor.save")));
        Button saveExit = addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.save_exit"), button ->
            requestSave(new MapEditorAction.SaveAndExit())).bounds(x + 153, y, 147, 20).build());
        boolean canSave = !view.saving() && fields.canPublish() && fields.conflicts().isEmpty();
        saveDraft.active = saveDraftExit.active = save.active = saveExit.active = canSave;
        saveExit.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.translatable("tooltip.veiled.map_editor.save_exit")));
        y += 26;
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.discard_exit"), button -> {
            if (view.dirty() || fields.hasPending()) confirmCancel();
            else MapEditorTools.send(new MapEditorAction.Exit());
        }).bounds(x, y, 300, 20).build());
        y += 26;
        var exit = addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.leave"), ignored ->
            MapEditorTools.send(new MapEditorAction.Exit())).bounds(x, y, 300, 20).build());
        exit.active = !view.saving() && !view.dirty() && !fields.hasPending();
        y += 26;
        labels.add(new FieldLabel(Component.translatable("screen.veiled.map_editor.editors", String.join(", ", view.editorNames())), x, y));
        if (view.saving()) labels.add(new FieldLabel(Component.translatable("screen.veiled.map_editor.saving"), x, y + 14));
        if (view.saving()) for (var child : children())
            if (child instanceof net.minecraft.client.gui.components.AbstractWidget widget
                    && widget.getY() >= layout.content().top()) widget.active = false;
        return y + 40;
    }

    private void confirmCancel() {
        MapEditorView view = ClientMapEditorState.view();
        if (view == null) return;
        minecraft.gui.setScreen(new net.minecraft.client.gui.screens.ConfirmScreen(confirmed -> {
            minecraft.gui.setScreen(this);
            MapEditorView current = ClientMapEditorState.view();
            if (confirmed && current != null && current.sessionId().equals(view.sessionId())) {
                MapEditorTools.send(new MapEditorAction.Cancel());
            }
        }, Component.translatable("screen.veiled.map_editor.cancel_title"),
            Component.translatable("screen.veiled.map_editor.cancel_message")));
    }

    private void requestSave(MapEditorAction action) {
        var view = ClientMapEditorState.view();
        if (view == null || view.saving()) return;
        if (!fields.canPublish()) {
            net.methanium.veiled.client.hud.ClientUiState.showError("map_editor_pending_fields",
                title, Component.translatable("screen.veiled.map_editor.apply_before_save", fields.pendingCount()), List.of());
            showPendingField(fields.pendingFieldKeys().getFirst());
            return;
        }
        MapEditorTools.send(action);
    }

    private void showPendingField(String key) {
        if (key.equals("name") || key.startsWith("setting:")) {
            activeTab = MapEditorTab.RULES;
            if (key.startsWith("setting:")) {
                settingQuery = key.substring("setting:".length());
            }
        } else if (key.equals("area") || key.equals("minY") || key.equals("maxY")) {
            activeTab = MapEditorTab.PLAY_AREA;
        } else {
            activeTab = MapEditorTab.LOCATIONS;
            choices().stream().filter(choice -> key.endsWith(":" + choice.target())).findFirst()
                .ifPresent(choice -> ClientMapEditorState.select(choice.target()));
        }
        scroll.reset();
        refresh();
        fields.focus(key);
        var box = fields.focusedBox();
        if (box != null) {
            scroll.scrollTo(box.getY() - layout.content().top(), contentHeight, layout.content().height());
            clearWidgets(); init();
        }
    }

    private void applyField(String key, MapEditorAction action) {
        if (fields.conflicted(key)) {
            net.methanium.veiled.client.hud.ClientUiState.showError("map_editor_conflict",
                Component.translatable("screen.veiled.map_editor.title"), Component.translatable("screen.veiled.map_editor.conflict"), java.util.List.of());
            return;
        }
        MapEditorTools.send(action);
    }

    private void reconcileFields(MapEditorView view) {
        fields.reconcile("name", view.displayName());
        fields.reconcile("area", Double.toString(view.playArea() == null ? 16 : view.playArea().radius()));
        fields.reconcile("minY", Integer.toString(view.verticalBounds() == null ? -10 : view.verticalBounds().minY()));
        fields.reconcile("maxY", Integer.toString(view.verticalBounds() == null ? 10 : view.verticalBounds().maxY()));
        for (var setting : net.methanium.veiled.config.GameSettingCatalog.all())
            fields.reconcile("setting:" + setting.id(), view.gameDefaults().getOrDefault(setting.id(), ""));
        for (var choice : choices()) {
            fields.reconcile("radius:" + choice.target(), Double.toString(choice.region() == null ? 1.5 : choice.region().radius()));
            fields.reconcile("tolerance:" + choice.target(), Double.toString(choice.region() == null
                ? net.methanium.veiled.map.PositionRegion.DEFAULT_VERTICAL_TOLERANCE : choice.region().verticalTolerance()));
        }
    }

    private int buildConflicts(int x, int y) {
        for (var entry : fields.conflicts().entrySet()) {
            Component explanation = Component.translatable("screen.veiled.map_editor.conflict_values", fieldName(entry.getKey()),
                entry.getValue().localValue(), entry.getValue().serverValue());
            Component conflict = Component.translatable("screen.veiled.map_editor.conflict");
            labels.add(new FieldLabel(conflict, x, y));
            y += font.split(conflict, 300).size() * font.lineHeight;
            labels.add(new FieldLabel(explanation, x, y));
            y += font.split(explanation, 300).size() * font.lineHeight;
            addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.use_server"), ignored -> {
                fields.acceptServer(entry.getKey()); refresh();
            }).bounds(x, y, 145, 20).build());
            addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.keep_local"), ignored -> {
                fields.keepLocalAndRebase(entry.getKey()); refresh();
            }).bounds(x + 155, y, 145, 20).build());
            y += 28;
        }
        return y;
    }

    private Component fieldName(String key) {
        String suffix = switch (key) {
            case "name" -> "display_name";
            case "area" -> "play_area_radius";
            case "minY" -> "minimum_y";
            case "maxY" -> "maximum_y";
            default -> null;
        };
        if (suffix != null) return Component.translatable("screen.veiled.map_editor." + suffix);
        if (key.startsWith("setting:")) return net.methanium.veiled.config.GameSettingCatalog.all().stream()
            .filter(setting -> key.equals("setting:" + setting.id())).findFirst()
            .<Component>map(setting -> Component.translatable(GameSettingText.labelKey(setting))).orElse(Component.literal(key));
        for (var choice : choices()) if (key.endsWith(":" + choice.target())) {
            return Component.translatable("screen.veiled.map_editor.conflict_target_field", choice.label(),
                Component.translatable("screen.veiled.map_editor." + (key.startsWith("radius:") ? "radius" : "vertical_tolerance")));
        }
        return Component.literal(key);
    }

    private void selectTab(MapEditorTab next) {
        if (activeTab == next) return;
        activeTab = next;
        scroll.reset();
        refresh();
    }

    private void focusIssue(net.methanium.veiled.network.view.MapEditorIssueView issue) {
        String prefix = "gameDefaults.";
        if (issue.path().startsWith(prefix)) {
            String settingId = issue.path().substring(prefix.length());
            if (net.methanium.veiled.config.GameSettingCatalog.all().stream()
                    .anyMatch(setting -> setting.id().equals(settingId))) {
                showPendingField("setting:" + settingId);
                return;
            }
        }
        var spatial = net.methanium.veiled.map.spatial.SpatialEditorTarget.fromPath(issue.path());
        if (spatial != null) { minecraft.gui.setScreen(new MapEditorSpatialScreen(this, spatial)); return; }
        if (issue.category().equals("cartography")) {
            var editor = ClientMapEditorState.cartographyPanel(this);
            editor.focusIssue(issue);
            minecraft.gui.setScreen(editor);
            return;
        }
        if (issue.location() != null) {
            ClientMapEditorState.focusIssue(issue);
            activeTab = MapEditorTab.PLAY_AREA;
        } else if (issue.target() != null) {
            ClientMapEditorState.select(issue.target());
            activeTab = MapEditorTab.LOCATIONS;
        } else if (issue.path().contains("playArea") || issue.path().contains("vertical") || issue.category().equals("world")) {
            activeTab = MapEditorTab.PLAY_AREA;
        } else if (issue.path().contains("slot") || issue.path().contains("execution")) {
            activeTab = MapEditorTab.ORDERING;
        } else activeTab = MapEditorTab.RULES;
        scroll.reset();
        refresh();
    }

    private void confirmRemoval(EditorTarget target, boolean execution) {
        MapEditorView view = ClientMapEditorState.view();
        if (view == null) return;
        String key = "screen.veiled.map_editor.remove_" + (execution ? "execution" : "slot");
        minecraft.gui.setScreen(new net.minecraft.client.gui.screens.ConfirmScreen(confirmed -> {
            minecraft.gui.setScreen(this);
            if (!confirmed) return;
            var current = ClientMapEditorState.view();
            if (current == null || !current.sessionId().equals(view.sessionId()) || current.draftRevision() != view.draftRevision()) {
                net.methanium.veiled.client.hud.ClientUiState.showError("map_editor_remove",
                    Component.translatable("screen.veiled.map_editor.title"), Component.translatable("screen.veiled.map_editor.stale_confirmation"), java.util.List.of());
                return;
            }
            MapEditorTools.send(execution ? new MapEditorAction.RemoveExecution(target.index()) : new MapEditorAction.RemoveSlot(target.index()));
        }, Component.translatable(key + ".title"), Component.translatable(key + ".message", target.index() + 1)));
    }

    @Override public void onClose() {
        fields.rememberFocus(getFocused());
        minecraft.gui.setScreen(null);
    }

    @Override public void clearFocus() {
        fields.rememberFocus(getFocused());
        super.clearFocus();
    }

    @Override protected void setInitialFocus() {
        if (!(getFocused() instanceof EditBox)) super.setInitialFocus();
    }

    private void refresh() {
        boolean searching = settingSearch != null && getFocused() == settingSearch;
        int cursor = searching ? settingSearch.getCursorPosition() : 0;
        fields.rememberFocus(getFocused());
        clearWidgets();
        init();
        if (searching && settingSearch != null && settingSearch.visible) {
            setFocused(settingSearch);
            settingSearch.setCursorPosition(Math.min(cursor, settingQuery.length()));
            settingSearch.setHighlightPos(settingSearch.getCursorPosition());
        }
    }

    private int errorHeight(String key, int maximumWidth) {
        return font.split(Component.translatable(key), maximumWidth).size() * font.lineHeight + 8;
    }

    private static Component overlayLabel(String id, boolean enabled) {
        return Component.literal(enabled ? "[x] " : "[ ] ")
            .append(Component.translatable("screen.veiled.map_editor.overlay_name." + id.replace('-', '_')));
    }

    private static Double parse(String value) {
        try {
            double parsed = Double.parseDouble(value);
            return Double.isFinite(parsed) ? parsed : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        if (layout == null || !layout.content().contains(mouseX, mouseY)
                || !scroll.scroll(vertical, contentHeight, layout.content().height()))
            return super.mouseScrolled(mouseX, mouseY, horizontal, vertical);
        refresh();
        return true;
    }

    @Override public void tick() {
        if (ClientMapEditorState.view() == null) { onClose(); return; }
        else if (!ClientMapEditorState.view().sessionId().equals(sessionId) || ClientMapEditorState.view().viewRevision() != revision
                || panoramaBusy!=net.methanium.veiled.client.panorama.ClientPanoramas.busy()) refresh();
        if (applyVertical != null) applyVertical.active = validVerticalBounds() && !ClientMapEditorState.view().saving()
            && !fields.conflicted("minY") && !fields.conflicted("maxY");
    }

    private boolean validVerticalBounds() {
        try {
            int min = Integer.parseInt(minimumY.getValue());
            int max = Integer.parseInt(maximumY.getValue());
            return min <= max && (minecraft.level == null || min >= minecraft.level.getMinY() && max <= minecraft.level.getMaxY());
        } catch (NumberFormatException invalid) {
            return false;
        }
    }

    @Override public boolean isPauseScreen() { return false; }

    @Override
    public boolean mouseClicked(net.minecraft.client.input.MouseButtonEvent event, boolean doubleClick) {
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public void extractRenderState(net.minecraft.client.gui.GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        if (layout == null) return;
        graphics.enableScissor(layout.content().left(), layout.content().top(), layout.content().right(), layout.content().bottom());
        int x = width / 2 - 150;
        for (var label : labels) drawFieldLabel(graphics, label.text(), label.x(), label.y());
        drawError(graphics, radiusError, x, radius == null ? 0 : radius.getY() + 52, 145);
        drawError(graphics, toleranceError, x + 155, verticalTolerance == null ? 0 : verticalTolerance.getY() + 52, 145);
        drawError(graphics, playAreaError, x, playAreaRadius == null ? 0 : playAreaRadius.getY() + 24, 300);
        if (minimumY != null && !validVerticalBounds()) drawError(graphics,
            Component.translatable("screen.veiled.map_editor.vertical_bounds_invalid",
                minecraft.level == null ? "?" : minecraft.level.getMinY(),
                minecraft.level == null ? "?" : minecraft.level.getMaxY()), x, minimumY.getY() + 52, 300);
        var view = ClientMapEditorState.view();
        graphics.disableScissor();
        if (headerLabel != null) graphics.text(font, Component.literal(font.substrByWidth(headerLabel, width - 16).getString()), 8, 8, 0xFFFFFFFF, false);
        if (selectedLabel != null) graphics.text(font, selectedLabel, 8, 26, 0xFFFFFFFF, false);
        if (!fields.conflicts().isEmpty()) graphics.text(font, Component.translatable("screen.veiled.map_editor.conflict_count", fields.conflicts().size()),
            x, height - 13, 0xFFFFAA55, false);
        else if (view != null) graphics.text(font, Component.translatable(view.saving() ? "screen.veiled.map_editor.saving"
            : fields.hasPending() ? "screen.veiled.map_editor.unapplied" : view.dirty() ? "hud.veiled.map_editor.unsaved" : "hud.veiled.map_editor.saved"),
            x, height - 13, 0xFFAAAAAA, false);
    }

    private void drawFieldLabel(net.minecraft.client.gui.GuiGraphicsExtractor graphics, Component label, int x, int y) {
        for (var line : font.split(label, 300)) {
            graphics.text(font, line, x, y, 0xFFAAAAAA, false);
            y += font.lineHeight;
        }
    }

    private void drawError(net.minecraft.client.gui.GuiGraphicsExtractor graphics, Component error, int x, int y, int maximumWidth) {
        if (error != null) RoleBookTextRenderer.drawWrapped(graphics, font,
            error.copy().withStyle(net.minecraft.ChatFormatting.RED), x, y, maximumWidth);
    }
}
