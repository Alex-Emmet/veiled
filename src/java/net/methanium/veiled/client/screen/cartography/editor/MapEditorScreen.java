package net.methanium.veiled.client.screen.cartography.editor;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.client.editor.*;

import net.methanium.veiled.client.screen.widgets.VerticalScrollState;

import java.util.ArrayList;
import java.util.List;

import net.methanium.veiled.client.editor.ClientMapEditorState;
import net.methanium.veiled.client.editor.MapEditorTools;
import net.methanium.veiled.map.authoring.target.EditorTarget;
import net.methanium.veiled.map.authoring.target.EditorTargetKind;
import net.methanium.veiled.map.authoring.MapEditorAction;
import net.methanium.veiled.network.view.cartography.MapEditorRegionView;
import net.methanium.veiled.network.view.cartography.MapEditorView;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class MapEditorScreen extends Screen {
    record Choice(EditorTarget target, Component label, MapEditorRegionView region) {}
    private final MapEditorFields fields = new MapEditorFields();
    private final MapEditorFieldBindings bindings = new MapEditorFieldBindings(fields, this::choices);
    private MapEditorGeometryPanel geometry;

    private long revision;
    private int issueOffset;
    private MapEditorView displayedView;
    private boolean pathSourceReady;
    private boolean panoramaBusy;
    private java.util.UUID sessionId;
    private String settingQuery = "";
    private EditBox settingSearch;
    private EditBox validationSearch;
    private final VerticalScrollState scroll = new VerticalScrollState();
    private int contentHeight;
    private Component selectedLabel;
    private Component headerLabel;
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
        if (view.kind() == net.methanium.veiled.map.model.MapKind.LOBBY) return List.copyOf(values);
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
        if (view.kind() == net.methanium.veiled.map.model.MapKind.LOBBY && activeTab == MapEditorTab.ORDERING) activeTab = MapEditorTab.LOCATIONS;
        revision = view.viewRevision();
        issueOffset = view.evidence().offset();
        displayedView = view;
        pathSourceReady = net.methanium.veiled.client.editor.navigation.ClientPathSource.source(view) != null;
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
        if (geometry == null) geometry = new MapEditorGeometryPanel(font, fields, new MapEditorGeometryPanel.Port() {
            public <T extends net.minecraft.client.gui.components.AbstractWidget> T add(T widget) { return addRenderableWidget(widget); }
            public void label(Component text, int x, int y) { labels.add(new FieldLabel(text, x, y)); }
            public void applyField(String key, MapEditorAction action) { bindings.applyField(key, action); }
            public void send(MapEditorAction action) { MapEditorTools.send(action); }
            public void close() { onClose(); }
        });
        geometry.resetWidgets();
        settingSearch = null;
        validationSearch = null;
        layout = MapEditorLayout.calculate(width, height);
        bindings.reconcileFields(view);
        buildHeader(view);
        buildTabNavigation();
        int start = layout.content().top() - scroll.offset();
        int firstContent = children().size();
        int y = buildActiveTab(view, selected, x, bindings.buildConflicts(x, start, font, this::addRenderableWidget,
            (text, lx, ly) -> labels.add(new FieldLabel(text, lx, ly)), this::refresh));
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
            if (tab == MapEditorTab.ORDERING && ClientMapEditorState.view().kind() == net.methanium.veiled.map.model.MapKind.LOBBY) continue;
            var button = addRenderableWidget(Button.builder(Component.translatable(tab.translationKey()), ignored -> selectTab(tab))
                .bounds(layout.tabs().left() + tab.ordinal() % columns * tabWidth,
                    layout.tabs().top() + tab.ordinal() / columns * 24, tabWidth - 3, 20).build());
            button.active = tab != activeTab;
        }
    }

    private int buildActiveTab(MapEditorView view, Choice selected, int x, int y) {
        var review = new MapEditorReviewPanel(font, this::addRenderableWidget,
            (text, lx, ly) -> labels.add(new FieldLabel(text, lx, ly)), this::choices, this::focusIssue,
            this::confirmRemoval, this::refresh, this::onClose,
            box -> { validationSearch = box; addRenderableWidget(box); }, (value, cursor) -> {
                ClientMapEditorState.validation().query(value); ClientMapEditorState.validation().requestPage(view, 0); scroll.reset(); refresh();
                if (validationSearch != null) { setFocused(validationSearch); validationSearch.setCursorPosition(Math.min(cursor, value.length())); }
            });
        return switch (activeTab) {
            case LOCATIONS -> {
                int next = buildPathBindingButton(selected, x, y);
                next = MapEditorLocationNavigation.build(view, selected, x, next, this::addRenderableWidget,
                    () -> minecraft.gui.setScreen(new MapEditorSpatialScreen(this, null)),
                    () -> minecraft.gui.setScreen(new MapEditorMarkerScreen(this)),
                    () -> minecraft.gui.setScreen(new MapOverviewScreen(this)), target -> {
                        var editor = ClientMapEditorState.cartographyPanel(this);
                        editor.focusWorldTarget(target);
                        minecraft.gui.setScreen(editor);
                    });
                next = geometry.buildLocationFields(selected, x, next);
                yield review.buildOverlays(x, geometry.buildLocationActions(selected, x, next));
            }
            case PLAY_AREA -> geometry.buildPlayAreaTab(view, x, geometry.buildAcoustic(x, y));
            case RULES -> new MapEditorRulesPanel(font, fields, new MapEditorRulesPanel.Port() {
                public <T extends net.minecraft.client.gui.components.AbstractWidget> T add(T widget) { return addRenderableWidget(widget); }
                public void label(Component text, int lx, int ly) { labels.add(new FieldLabel(text, lx, ly)); }
                public void applyField(String key, MapEditorAction action) { bindings.applyField(key, action); }
                public String query() { return settingQuery; }
                public void searchBox(EditBox box) { settingSearch = box; }
                public void searchChanged(String value, int cursor) {
                    settingQuery = value; scroll.reset(); refresh();
                    setFocused(settingSearch); settingSearch.setCursorPosition(Math.min(cursor, value.length()));
                }
            }).build(view, x, y);
            case ORDERING -> review.buildOrderingTab(view, x, y);
            case CARTOGRAPHY -> buildCartographyTab(view, x, y);
            case VALIDATION -> review.buildValidationTab(view, x, y);
            case SAVE -> new MapEditorPublicationControls(font, this::addRenderableWidget,
                (text, lx, ly) -> labels.add(new FieldLabel(text, lx, ly)), fields, layout, this, title,
                this::children, screen -> minecraft.gui.setScreen(screen), bindings::fieldName, this::showPendingField, this::refresh)
                .buildSaveTab(view, x, y);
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
            net.methanium.veiled.client.panorama.ClientPanoramas.edit(net.methanium.veiled.network.payload.setup.map.PanoramaProtocol.Action.BEGIN,minecraft.player.getYRot());
            minecraft.gui.setScreen(new net.methanium.veiled.client.panorama.PanoramaCaptureScreen(this));
        }).bounds(x,y,300,20).build()).active=!net.methanium.veiled.client.panorama.ClientPanoramas.busy();y+=26;
        addRenderableWidget(Button.builder(Component.translatable("panorama.veiled.preview"),ignored -> minecraft.gui.setScreen(
            new net.methanium.veiled.client.panorama.PanoramaPreviewScreen(this,view.panorama(),true))).bounds(x,y,145,20).build()).active=view.panorama()!=null;
        addRenderableWidget(Button.builder(Component.translatable("panorama.veiled.remove"),ignored ->
            net.methanium.veiled.client.panorama.ClientPanoramas.edit(net.methanium.veiled.network.payload.setup.map.PanoramaProtocol.Action.REMOVE,0))
            .bounds(x+155,y,145,20).build()).active=view.panorama()!=null && !net.methanium.veiled.client.panorama.ClientPanoramas.busy();
        return y+26;
    }

    private void buildFooter(MapEditorView view, int x) {
        int y = layout.footer().top();
        if (activeTab != MapEditorTab.VALIDATION && ClientMapEditorState.validation().hasSelection()) {
            var back = addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.return_validation"), ignored -> {
                activeTab = MapEditorTab.VALIDATION; scroll.reset(); refresh();
                scroll.scrollTo(ClientMapEditorState.validation().scrollOffset(layout.content().top()), contentHeight, layout.content().height()); refresh();
            }).bounds(x, y - 22, 140, 20).build());
            back.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.translatable("screen.veiled.map_editor.validation_state."
                + ClientMapEditorState.validation().state(view).name().toLowerCase(java.util.Locale.ROOT))));
        }
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.close_panel"), ignored -> onClose())
            .bounds(x, y, 140, 20).build());
        Button undo = addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.undo"), button ->
            MapEditorTools.send(new MapEditorAction.Undo())).bounds(x + 145, y, 75, 20).build());
        undo.active = view.canUndo() && !view.saving();
        undo.setTooltip(net.minecraft.client.gui.components.Tooltip.create(
            Component.translatable(view.pathSource().windowed() ? "tooltip.veiled.map_editor.undo_draft_author"
                : "tooltip.veiled.map_editor.undo_author", view.undoAuthor())));
        Button redo = addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.redo"), button ->
            MapEditorTools.send(new MapEditorAction.Redo())).bounds(x + 225, y, 75, 20).build());
        redo.active = view.canRedo() && !view.saving();
        if (view.pathSource().windowed()) {
            redo.setTooltip(net.minecraft.client.gui.components.Tooltip.create(
                Component.translatable("tooltip.veiled.map_editor.redo_draft")));
        }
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

    private int buildPathBindingButton(Choice selected, int x, int y) {
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.map_editor.path_binding.title"),
            ignored -> {
                var target = selected.target().kind() == EditorTargetKind.SEAT ? EditorTarget.meetingArea() : selected.target();
                var destination = net.methanium.veiled.client.editor.navigation.PathEditorDestinations.from(ClientMapEditorState.view())
                    .stream().filter(entry -> target.equals(entry.target())).findFirst().orElse(null);
                openPathInspector(destination == null ? null : destination.value().id(), null);
            })
            .bounds(x, y, 300, 20).build());
        return y + 26;
    }

    public void openPathInspector(java.util.UUID destination, java.util.UUID point) {
        net.minecraft.client.Minecraft.getInstance().gui.setScreen(new MapEditorPathBindingScreen(this, destination, point, null));
    }

    private void selectTab(MapEditorTab next) {
        if (activeTab == next) return;
        activeTab = next;
        scroll.reset();
        refresh();
    }

    private void focusIssue(net.methanium.veiled.network.view.cartography.MapEditorIssueView issue) {
        var view = ClientMapEditorState.view();
        if (view == null) return;
        ClientMapEditorState.validation().select(view, issue, scroll.offset(), layout.content().top());
        if (ClientMapEditorState.validation().state(view)
                != net.methanium.veiled.client.editor.validation.EditorValidationWorklist.State.REPORTED) return;
        if (issue.pathSubject() instanceof net.methanium.veiled.map.validation.PathIssueSubject.Binding binding) {
            minecraft.gui.setScreen(new MapEditorPathBindingScreen(this, binding.objectId(), null, binding.objectId() == null ? binding.destination() : null));
            return;
        }
        String prefix = "gameDefaults.";
        if (issue.path().startsWith(prefix)) {
            String settingId = issue.path().substring(prefix.length());
            if (net.methanium.veiled.config.settings.GameSettingCatalog.all().stream()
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
        if (activeTab == MapEditorTab.VALIDATION) ClientMapEditorState.validation().refreshLanguage(ClientMapEditorState.view());
        if (!ClientMapEditorState.view().sessionId().equals(sessionId) || ClientMapEditorState.view().viewRevision() != revision
                || ClientMapEditorState.view().evidence().offset() != issueOffset || ClientMapEditorState.view() != displayedView
                || pathSourceReady != (net.methanium.veiled.client.editor.navigation.ClientPathSource.source(ClientMapEditorState.view()) != null)
                || panoramaBusy!=net.methanium.veiled.client.panorama.ClientPanoramas.busy()) refresh();
        if (geometry != null) geometry.tick(ClientMapEditorState.view().saving());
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
        geometry.renderErrors(graphics, x);
        var view = ClientMapEditorState.view();
        graphics.disableScissor();
        if (view != null && view.sessionId().equals(sessionId)) {
            if (activeTab == MapEditorTab.SAVE) {
                net.methanium.veiled.client.onboarding.OnboardingExposure.editorTopic(this, "editor.draft", view.draftRevision());
                net.methanium.veiled.client.onboarding.OnboardingExposure.editorTopic(this, "editor.publication", view.draftRevision());
                if (!view.editorNames().isEmpty())
                    net.methanium.veiled.client.onboarding.OnboardingExposure.editorTopic(this, "editor.shared_changes", view.draftRevision());
            } else if (activeTab == MapEditorTab.VALIDATION) {
                net.methanium.veiled.client.onboarding.OnboardingExposure.editorTopic(this, "editor.validation", view.draftRevision());
            }
        }
        if (headerLabel != null) graphics.text(font, Component.literal(font.substrByWidth(headerLabel, width - 16).getString()), 8, 8, 0xFFFFFFFF, false);
        if (selectedLabel != null) graphics.text(font, selectedLabel, 8, 26, 0xFFFFFFFF, false);
        if (!fields.conflicts().isEmpty()) graphics.text(font, Component.translatable("screen.veiled.map_editor.conflict_count", fields.conflicts().size()),
            x, height - 13, 0xFFFFAA55, false);
        else if (view != null) {
            var progress = net.methanium.veiled.client.editor.EditorSavePresentation.text(ClientMapEditorState.saveProgress());
            graphics.text(font, progress != null ? progress : Component.translatable(view.saving() ? "screen.veiled.map_editor.saving"
                : fields.hasPending() ? "screen.veiled.map_editor.unapplied" : view.dirty() ? "hud.veiled.map_editor.unsaved" : "hud.veiled.map_editor.saved"),
                x, height - 13, 0xFFAAAAAA, false);
        }
    }

    private void drawFieldLabel(net.minecraft.client.gui.GuiGraphicsExtractor graphics, Component label, int x, int y) {
        for (var line : font.split(label, 300)) {
            graphics.text(font, line, x, y, 0xFFAAAAAA, false);
            y += font.lineHeight;
        }
    }


}
