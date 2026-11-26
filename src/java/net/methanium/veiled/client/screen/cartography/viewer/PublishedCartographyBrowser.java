package net.methanium.veiled.client.screen.cartography.viewer;

import net.methanium.veiled.map.cartography.model.*;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.client.cartography.*;

import java.util.*;
import net.methanium.veiled.client.cartography.ClientCartographyCatalogueState;
import net.methanium.veiled.hosting.catalogue.release.MapFamilyKey;
import net.methanium.veiled.network.view.cartography.CartographyCatalogueEntry;
import net.methanium.veiled.network.view.cartography.CartographyDocumentKey;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class PublishedCartographyBrowser extends ReferencePanel {
    private final Screen shell;
    private int page;
    private String query = "";
    private MapFamilyKey family;
    private CartographyDocumentKey selected;
    private CartographyPanel document;
    private long revision = -1;
    private long pageRevision = -1, searchAt;
    private boolean showLastPage;
    private String failure;
    private final CartographyCatalogueModel catalogue=new CartographyCatalogueModel();
    private String selectedVersion="";
    private boolean embedded;
    private int warningTop, warningLines, warningOffset, capacity;
    private List<net.minecraft.util.FormattedCharSequence> warning = List.of();
    record BodyLayout(int listBottom, int warningTop, int warningLines, int capacity) {}
    static BodyLayout bodyLayout(int height, int lineHeight, int warningCount) {
        int warningSpace = Math.max(0, height - 24 - 4 - (40 + 24 + lineHeight) - 4);
        int lines = Math.min(warningCount, warningSpace / lineHeight);
        int top = height - 24 - (lines == 0 ? 0 : 4 + lines * lineHeight);
        int bottom = lines == 0 ? height - 24 : top - 4;
        int spare = bottom - 40 - 24 - lineHeight;
        return new BodyLayout(bottom, top, lines, spare < 0 ? 0 : 1 + spare / 42);
    }
    public void initInBody(int width, int bodyHeight) {
        embedded = true;
        init(width, bodyHeight);
    }
    public PublishedCartographyBrowser(Screen shell) { super(Component.translatable("screen.veiled.room.maps")); this.shell = shell; }
    private int pageSize() {
        if (!embedded) return Math.max(1, (height - 72) / 42);
        return capacity;
    }
    @Override protected void init() {
        if (document != null) { if (embedded) document.initInBody(width, height); else document.init(width, height); addWidget(document); return; }
        var search = new EditBox(font, 12, 12, Math.max(1, width - 24), 20, Component.translatable("screen.veiled.settings.search"));
        search.setMaxLength(128);
        search.setValue(query); addRenderableWidget(search);
        search.setResponder(value -> {
            query = value; page = 0;
            searchAt = System.nanoTime() + 250_000_000L;
        });
        catalogue.update(ClientCartographyCatalogueState.entries());
        var entries = rows();
        String status = status();
        warning = status == null ? List.of() : font.split(Component.translatable(status), Math.max(1, width - 24));
        var body = bodyLayout(height, font.lineHeight, warning.size());
        warningLines = embedded ? body.warningLines() : warning.size();
        warningOffset = Math.clamp(warningOffset, 0, Math.max(0, warning.size() - warningLines));
        warningTop = body.warningTop();
        capacity = body.capacity();
        int pageCapacity = pageSize();
        page = pageCapacity == 0 ? 0 : Math.min(page, Math.max(0, (entries.size() - 1) / pageCapacity));
        int y = 40;
        for (var entry : entries.stream().skip((long) page * pageSize()).limit(pageSize()).toList()) {
            boolean showVersions = family == null && entry.family() != null;
            var button = addRenderableWidget(Button.builder(Component.literal(entry.displayName()+(entry.versionLabel().isEmpty()?"":" · "+entry.versionLabel())), ignored -> {
                selectedVersion=entry.versionLabel();selected = entry.document(); warningOffset = 0; ClientCartographyCatalogueState.open(selected); rebuildWidgets();
            }).bounds(12, y, Math.max(1, width - (showVersions ? 116 : 24)), 20).build());
            button.active = entry.document() != null && !ClientCartographyCatalogueState.loading()
                && ClientCartographyCatalogueState.catalogueFailure() == null;
            if (showVersions) {
                addRenderableWidget(Button.builder(Component.translatable("hosting.veiled.versions"), ignored -> {
                    family = entry.family();
                    browse();
                    rebuildWidgets();
                }).bounds(width - 100, y, 88, 20).build()).active = !ClientCartographyCatalogueState.loading();
            }
            y += 42;
        }
        boolean moreRows = pageCapacity > 0 && (long) (page + 1) * pageCapacity < entries.size();
        addRenderableWidget(Button.builder(Component.literal("<"), ignored -> move(false, page > 0))
            .bounds(12, height - 24, 28, 20).build()).active = page > 0 || ClientCartographyCatalogueState.hasPreviousPage();
        addRenderableWidget(Button.builder(Component.literal(">"), ignored -> move(true, moreRows))
            .bounds(width - 40, height - 24, 28, 20).build()).active = moreRows || ClientCartographyCatalogueState.hasNextPage();
        if (selected != null && ClientCartographyCatalogueState.failure() != null)
            addRenderableWidget(Button.builder(Component.translatable("screen.veiled.setup.retry"), ignored -> ClientCartographyCatalogueState.open(selected))
                .bounds(width / 2 - 60, height - 24, 120, 20).build());
        else if (ClientCartographyCatalogueState.catalogueFailure() != null)
            addRenderableWidget(Button.builder(Component.translatable("screen.veiled.setup.retry"), ignored -> ClientCartographyCatalogueState.retryCatalogue())
                .bounds(width / 2 - 60, height - 24, 120, 20).build());
        else if (family != null)
            addRenderableWidget(Button.builder(Component.translatable("gui.back"), ignored -> {
                family = null;
                browse();
                rebuildWidgets();
            }).bounds(width / 2 - 60, height - 24, 120, 20).build());
    }

    private void move(boolean forward, boolean withinPage) {
        if (withinPage) {
            page += forward ? 1 : -1;
        } else {
            selected = null;
            ClientCartographyCatalogueState.cancel();
            showLastPage = !forward;
            ClientCartographyCatalogueState.turnPage(forward);
        }
        rebuildWidgets();
    }

    private void browse() {
        searchAt = 0;
        selected = null;
        showLastPage = false;
        ClientCartographyCatalogueState.cancel();
        ClientCartographyCatalogueState.browse(query, family);
    }

    private List<CartographyCatalogueEntry> rows() {
        return family == null ? catalogue.rows("") : ClientCartographyCatalogueState.entries();
    }

    private String status() {
        if (selected != null && ClientCartographyCatalogueState.document(selected) == null) {
            String error = ClientCartographyCatalogueState.failure();
            return error == null ? "screen.veiled.setup.loading" : error;
        }
        if (ClientCartographyCatalogueState.loading()) return "screen.veiled.setup.loading";
        return ClientCartographyCatalogueState.catalogueFailure();
    }

    @Override public void tick() {
        ClientCartographyCatalogueState.tickCatalogue();
        if (document != null) { document.tick(); return; }
        if (!ClientCartographyCatalogueState.browsing() || searchAt != 0 && System.nanoTime() - searchAt >= 0) browse();
        String nextFailure = ClientCartographyCatalogueState.failure();
        if (!Objects.equals(failure, nextFailure)) { failure = nextFailure; warningOffset = 0; rebuildWidgets(); }
        if (selected != null) {
            var key = selected;
            var book = ClientCartographyCatalogueState.document(key);
            if (book != null) { document = new CartographyPanel(
                new CartographyViewSource() {
                    @Override public net.methanium.veiled.map.cartography.model.CartographyDefinition document() { return book; }
                    @Override public String initialPageId() { return book.basePageId(); }
                    @Override public String identity() { return key.toString(); }
                    @Override public WorldPosition worldPosition() { return null; }
                    @Override public boolean allowAnnotations() { return false; }
                    @Override public boolean available() { return ClientCartographyCatalogueState.document(key) == book; }
                    @Override public void rememberPage(String page) {}
                    @Override public net.methanium.veiled.client.cartography.ClientLiveMapViewport openViewport(Runnable changed) {
                        return ClientCartographyCatalogueState.openViewport(key, changed);
                    }
                    @Override public void closeViewport(net.methanium.veiled.client.cartography.ClientLiveMapViewport viewport) {
                        ClientCartographyCatalogueState.closeViewport(viewport);
                    }
                }, this, shell); rebuildWidgets(); return; }
        }
        if (pageRevision != ClientCartographyCatalogueState.pageRevision()) {
            pageRevision = ClientCartographyCatalogueState.pageRevision();
            page = showLastPage ? Integer.MAX_VALUE : 0;
            showLastPage = false;
            if (selected != null && ClientCartographyCatalogueState.entries().stream().noneMatch(row -> selected.equals(row.document()))) selected = null;
        }
        if (revision != ClientCartographyCatalogueState.revision()) {
            revision = ClientCartographyCatalogueState.revision();
            int caret = getFocused() instanceof EditBox search ? search.getCursorPosition() : -1;
            rebuildWidgets();
            if (caret >= 0) {
                for (var child : children()) if (child instanceof EditBox search) {
                    setFocused(search);
                    search.setCursorPosition(caret);
                    search.setHighlightPos(caret);
                    break;
                }
            }
        }
    }
    @Override public void extractBackground(GuiGraphicsExtractor g, int x, int y, float delta) {}
    @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        if (embedded && document == null && warningLines > 0 && warning.size() > warningLines
                && x >= 12 && x < width - 12 && y >= warningTop && y < height - 24 && vertical != 0) {
            warningOffset = Math.clamp(warningOffset + (vertical > 0 ? -1 : 1), 0, warning.size() - warningLines);
            return true;
        }
        return super.mouseScrolled(x, y, horizontal, vertical);
    }
    @Override public void extractRenderState(GuiGraphicsExtractor g, int x, int y, float delta) {
        if (document != null) { document.extractRenderState(g, x, y, delta);
            if(!embedded && !selectedVersion.isEmpty())g.text(font,Component.literal(selectedVersion),12,12,0xFFFFFFFF,false);return; }
        super.extractRenderState(g, x, y, delta);
        var entries = rows();
        int top = 64;
        for (var e : entries.stream().skip((long) page * pageSize()).limit(pageSize()).toList()) {
            var text = Component.translatable(e.document() == null ? "screen.veiled.catalogue.no_preview" : !e.compatible()
                ? "screen.veiled.catalogue.incompatible" : !e.packageAvailable()
                ? "screen.veiled.catalogue.browse_only" : e.selected() ? "screen.veiled.catalogue.selected" : "screen.veiled.catalogue.published");
            g.text(font, text, 12, top, 0xFFAAAAAA, false); top += 42;
        }
        if (embedded) {
            int lineY = warningTop;
            for (var line : warning.subList(warningOffset, warningOffset + warningLines)) {
                g.text(font, line, 12, lineY, 0xFFFFFFFF, false); lineY += font.lineHeight;
            }
            if (warning.size() > warningLines && x >= 12 && x < width - 12 && y >= warningTop && y < height - 24) {
                g.setTooltipForNextFrame(font, Component.translatable(Objects.requireNonNullElse(status(), "screen.veiled.setup.loading")), x, y);
            }
        } else if (status() != null) {
            g.text(font, Component.translatable(status()), 12, height - 40, 0xFFFFFFFF, false);
        }
    }
    @Override public void onClose() {
        if (document != null) document.removed();
        if (document != null || selected != null) { document = null; selected = null; ClientCartographyCatalogueState.cancel(); rebuildWidgets(); }
        else if (family != null) { family = null; browse(); rebuildWidgets(); }
        else shell.onClose();
    }
    public void leave() {
        if (document != null) document.removed();
        document = null;
        selected = null;
        ClientCartographyCatalogueState.cancel();
        ClientCartographyCatalogueState.stopBrowsing();
    }
}
