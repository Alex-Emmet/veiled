package net.methanium.veiled.client.screen;

import java.util.*;
import net.methanium.veiled.client.ClientCartographyCatalogueState;
import net.methanium.veiled.network.view.CartographyDocumentKey;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class PublishedCartographyBrowser extends ReferencePanel {
    private final Screen shell;
    private int page;
    private String query = "";
    private CartographyDocumentKey selected;
    private CartographyPanel document;
    private long revision = -1;
    private String failure;
    private final CartographyCatalogueModel catalogue=new CartographyCatalogueModel();
    private String selectedVersion="";
    public PublishedCartographyBrowser(Screen shell) { super(Component.translatable("screen.veiled.room.maps")); this.shell = shell; }
    private int pageSize() { return Math.max(1, (height - 132) / 42); }
    @Override protected void init() {
        if (document != null) { document.init(width, height); addWidget(document); return; }
        var search = new EditBox(font, 12, 12, Math.max(1, width - 24), 20, Component.translatable("screen.veiled.settings.search"));
        search.setValue(query); addRenderableWidget(search);
        search.setResponder(value -> {
            query = value; page = 0;
            int cursor = search.getCursorPosition();
            rebuildWidgets();
            for (var child : children()) if (child instanceof EditBox field) {
                setFocused(field); field.setCursorPosition(cursor); field.setHighlightPos(cursor); break;
            }
        });
        catalogue.update(ClientCartographyCatalogueState.entries());
        var entries = catalogue.rows(query);
        page = Math.min(page, Math.max(0, (entries.size() - 1) / pageSize()));
        int y = 40;
        for (var entry : entries.stream().skip((long) page * pageSize()).limit(pageSize()).toList()) {
            var button = addRenderableWidget(Button.builder(Component.literal(entry.displayName()+(entry.versionLabel().isEmpty()?"":" · "+entry.versionLabel())), ignored -> {
                selectedVersion=entry.versionLabel();selected = entry.document(); ClientCartographyCatalogueState.open(selected);
            }).bounds(12, y, Math.max(1, width - (entry.family()==null?24:116)), 20).build());
            button.active = entry.document() != null;
            if(entry.family()!=null)addRenderableWidget(Button.builder(Component.translatable("hosting.veiled.versions"),ignored -> {
                catalogue.nextVersion(entry);rebuildWidgets();
            }).bounds(width-100,y,88,20).build()).active=catalogue.versions(entry).size()>1;
            y += 42;
        }
        addRenderableWidget(Button.builder(Component.literal("<"), ignored -> { page = Math.max(0, page - 1); rebuildWidgets(); })
            .bounds(12, height - 84, 28, 20).build());
        addRenderableWidget(Button.builder(Component.literal(">"), ignored -> { page++; rebuildWidgets(); })
            .bounds(width - 40, height - 84, 28, 20).build());
        if (selected != null && ClientCartographyCatalogueState.failure() != null)
            addRenderableWidget(Button.builder(Component.translatable("screen.veiled.setup.retry"), ignored -> ClientCartographyCatalogueState.open(selected))
                .bounds(width / 2 - 60, height - 84, 120, 20).build());
    }
    @Override public void tick() {
        if (document != null) { document.tick(); return; }
        String nextFailure = ClientCartographyCatalogueState.failure();
        if (!Objects.equals(failure, nextFailure)) { failure = nextFailure; rebuildWidgets(); }
        if (selected != null) {
            var book = ClientCartographyCatalogueState.document(selected);
            if (book != null) { document = new CartographyPanel(
                new CartographyViewSource() {
                    @Override public net.methanium.veiled.map.cartography.CartographyDefinition document() { return book; }
                    @Override public String initialPageId() { return book.basePageId(); }
                    @Override public String identity() { return selected.toString(); }
                    @Override public WorldPosition worldPosition() { return null; }
                    @Override public boolean allowAnnotations() { return false; }
                    @Override public boolean available() { return true; }
                    @Override public void rememberPage(String page) {}
                }, this, shell); rebuildWidgets(); return; }
        }
        if (revision != ClientCartographyCatalogueState.revision()) { revision = ClientCartographyCatalogueState.revision(); rebuildWidgets(); }
    }
    @Override public void extractBackground(GuiGraphicsExtractor g, int x, int y, float delta) {}
    @Override public void extractRenderState(GuiGraphicsExtractor g, int x, int y, float delta) {
        if (document != null) { document.extractRenderState(g, x, y, delta);
            if(!selectedVersion.isEmpty())g.text(font,Component.literal(selectedVersion),12,12,0xFFFFFFFF,false);return; }
        super.extractRenderState(g, x, y, delta);
        var entries = catalogue.rows(query);
        int top = 64;
        for (var e : entries.stream().skip((long) page * pageSize()).limit(pageSize()).toList()) {
            var text = Component.translatable(e.document() == null ? "screen.veiled.catalogue.no_preview" : !e.compatible()
                ? "screen.veiled.catalogue.incompatible" : !e.packageAvailable()
                ? "screen.veiled.catalogue.browse_only" : e.selected() ? "screen.veiled.catalogue.selected" : "screen.veiled.catalogue.published");
            g.text(font, text, 12, top, 0xFFAAAAAA, false); top += 42;
        }
        if (selected != null && ClientCartographyCatalogueState.document(selected) == null)
            g.text(font, Component.translatable(ClientCartographyCatalogueState.failure() == null ? "screen.veiled.setup.loading" : ClientCartographyCatalogueState.failure()),
                12, height - 100, 0xFFFFFFFF, false);
    }
    @Override public void onClose() {
        if (document != null || selected != null) { document = null; selected = null; ClientCartographyCatalogueState.cancel(); rebuildWidgets(); }
        else shell.onClose();
    }
    public void leave() {
        if (selected != null && document == null) selected = null;
        ClientCartographyCatalogueState.cancel();
    }
}
