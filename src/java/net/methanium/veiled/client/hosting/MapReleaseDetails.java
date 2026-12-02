package net.methanium.veiled.client.hosting;

import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.client.presentation.TechnicalIdentifierText;
import net.methanium.veiled.client.screen.setup.room.RoomNavigation;
import net.methanium.veiled.hosting.HostCompatibility;
import net.methanium.veiled.hosting.catalogue.release.MapCompatibility;
import net.methanium.veiled.hosting.catalogue.release.MapRelease;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

final class MapReleaseDetails extends Screen {
    private static final int IDENTIFIER_BUDGET = 17;

    private record Row(Component label, TechnicalIdentifierText.Value value) {}

    private final Screen parent;
    private final List<Row> rows;
    private int page;

    MapReleaseDetails(Screen parent, MapRelease release) {
        super(Component.translatable("hosting.veiled.release_details"));
        this.parent = parent;
        var entries = new ArrayList<Row>();
        entries.add(new Row(Component.translatable("hosting.veiled.archive_sha256"),
            TechnicalIdentifierText.compact(release.selection().archiveSha256(), IDENTIFIER_BUDGET)));
        var compatibility = release.compatibility();
        for (var mismatch : compatibility.mismatches(HostCompatibility.current(compatibility.requiredStemIds()))) {
            for (boolean required : new boolean[] {true, false}) {
                var label = Component.translatable(required ? "hosting.veiled.identifier_required" : "hosting.veiled.identifier_installed",
                    Component.translatable("hosting.veiled.compatibility." + mismatch.category()));
                entries.add(new Row(label, mismatchValue(mismatch, required ? mismatch.required() : mismatch.installed())));
            }
        }
        rows = List.copyOf(entries);
    }

    static TechnicalIdentifierText.Value mismatchValue(MapCompatibility.Mismatch mismatch, String full) {
        return switch (mismatch.category()) {
            case "content" -> TechnicalIdentifierText.contentDigest(full, IDENTIFIER_BUDGET);
            case "build", "legacy_mods" -> TechnicalIdentifierText.compact(full, IDENTIFIER_BUDGET);
            default -> new TechnicalIdentifierText.Value(full, full);
        };
    }

    @Override protected void init() {
        int visibleRows = Math.max(1, (height - 54) / 24);
        page = Math.min(page, (rows.size() - 1) / visibleRows);
        int panelWidth = Math.min(460, width - 16);
        int left = (width - panelWidth) / 2;
        int firstRow = page * visibleRows;
        for (int i = firstRow; i < Math.min(rows.size(), firstRow + visibleRows); i++) {
            var row = rows.get(i);
            int y = 20 + (i - firstRow) * 24;
            var label = row.label().copy().append(" · ").append(row.value().compact());
            int copyWidth = 84;
            int labelWidth = panelWidth - copyWidth - 4;
            addRenderableWidget(new StringWidget(left, y, labelWidth, 20, label, font));
            var copy = Button.builder(Component.translatable("hosting.veiled.copy_full_identifier"),
                button -> minecraft.keyboardHandler.setClipboard(row.value().full()))
                .bounds(left + labelWidth + 4, y, copyWidth, 20).build();
            copy.setTooltip(Tooltip.create(label));
            addRenderableWidget(copy);
        }
        int footer = height - 24;
        addRenderableWidget(Button.builder(Component.literal("<"), button -> {
            page--;
            rebuildWidgets();
        }).bounds(left, footer, 24, 20).build()).active = page > 0;
        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back"), button -> onClose())
            .bounds(left + 28, footer, panelWidth - 56, 20).build());
        addRenderableWidget(Button.builder(Component.literal(">"), button -> {
            page++;
            rebuildWidgets();
        }).bounds(left + panelWidth - 24, footer, 24, 20).build()).active = firstRow + visibleRows < rows.size();
    }

    @Override public void onClose() { minecraft.gui.setScreen(RoomNavigation.child(parent)); }
    @Override public boolean isPauseScreen() { return false; }
}
