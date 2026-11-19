package net.methanium.veiled.client.screen.inventory;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.client.session.*;

import net.methanium.veiled.client.screen.inventory.HotbarLayout;

import java.util.List;
import java.util.UUID;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;
import net.methanium.veiled.client.session.ClientGameState;

final class RecipientPicker {
    interface Request { void send(String action, UUID recipient, UUID targetItem); }
    private final VeiledScreen screen;
    private final Request request;
    private final Runnable cancel;
    private UUID selectedRecipient;
    private String recipientSearch = "";
    private int recipientPage;
    private EditBox recipientSearchBox;
    private java.util.Map<UUID, String> recipientCandidates = java.util.Map.of();
    private String action;
    private int height;

    RecipientPicker(VeiledScreen screen, Request request, Runnable cancel) {
        this.screen = screen;
        this.request = request;
        this.cancel = cancel;
    }
    void reset() { selectedRecipient = null; recipientSearch = ""; recipientPage = 0; }
    EditBox searchBox() { return recipientSearchBox; }
    void scroll(double vertical) { recipientPage += vertical > 0 ? -1 : vertical < 0 ? 1 : 0; }
    boolean candidatesUnchanged() {
        return recipientCandidates.equals(eligibleRecipients().stream().collect(
            java.util.stream.Collectors.toMap(candidate -> candidate.id(), candidate -> candidate.name())));
    }
    void extract(GuiGraphicsExtractor graphics, int width, int height) {
        int w = Math.min(300, width - 16), x = (width - w) / 2;
        graphics.fill(x - 4, 6, x + w + 4, recipientBottom() + 4, 0xF0302A22);
        graphics.centeredText(screen.railFont(), Component.translatable("screen.veiled.recipient." + action),
            width / 2, 12, 0xFFF2E8D2);
        int matches = filteredRecipients().size();
        graphics.centeredText(screen.railFont(), Component.translatable("screen.veiled.recipient.page", recipientPage + 1,
            Math.max(1, (matches + recipientRows() - 1) / recipientRows())), width / 2, recipientBottom() - 58, 0xFFF2E8D2);
        if (matches == 0) graphics.centeredText(screen.railFont(), Component.translatable("screen.veiled.recipient.empty"),
            width / 2, 56, 0xFFF2E8D2);
    }

    private List<net.methanium.veiled.network.view.gameplay.publicview.PlayerPublicView> eligibleRecipients() {
        var view = ClientGameState.view();
        return view == null ? List.of() : view.players().stream()
            .filter(candidate -> candidate.alive() && !candidate.id().equals(view.selfId())).toList();
    }

    private int recipientBottom() { return Math.min(height - 8, HotbarLayout.y(height) - 30); }
    private int recipientRows() { return Math.max(1, (recipientBottom() - 112) / 22); }

    private List<net.methanium.veiled.network.view.gameplay.publicview.PlayerPublicView> filteredRecipients() {
        return eligibleRecipients().stream().filter(candidate -> candidate.name().toLowerCase(java.util.Locale.ROOT)
            .contains(recipientSearch.toLowerCase(java.util.Locale.ROOT))).toList();
    }

    void init(String action, int width, int height) {
        this.action = action;
        this.height = height;
        int w = Math.min(300, width - 16), x = (width - w) / 2, bottom = recipientBottom();
        var candidates = eligibleRecipients();
        recipientCandidates = candidates.stream().collect(java.util.stream.Collectors.toMap(candidate -> candidate.id(), candidate -> candidate.name()));
        var selected = candidates.stream().filter(candidate -> candidate.id().equals(selectedRecipient)).findFirst().orElse(null);
        if (selected == null) selectedRecipient = null;
        var filtered = filteredRecipients();
        int count = recipientRows();
        recipientPage = Math.clamp(recipientPage, 0, Math.max(0, (filtered.size() - 1) / count));
        recipientSearchBox = screen.addRailWidget(new EditBox(screen.railFont(), x, 26, w, 20,
            Component.translatable("screen.veiled.recipient.search")));
        recipientSearchBox.setHint(Component.translatable("screen.veiled.recipient.search"));
        recipientSearchBox.setValue(recipientSearch);
        recipientSearchBox.setResponder(value -> {
            recipientSearch = value;
            recipientPage = 0;
            screen.rebuildRailWidgets();
            screen.focusPicker(recipientSearchBox);
        });
        int start = recipientPage * count;
        for (int i = start; i < Math.min(filtered.size(), start + count); i++) {
            var candidate = filtered.get(i);
            var name = Component.literal(candidate.name());
            var row = screen.addRailWidget(Button.builder(Component.literal(candidate.id().equals(selectedRecipient) ? "> " : "")
                .append(name), ignored -> { selectedRecipient = candidate.id(); screen.rebuildRailWidgets(); })
                .bounds(x, 50 + (i - start) * 22, w, 20).build());
            row.setTooltip(Tooltip.create(name));
            if (candidate.id().equals(selectedRecipient)) screen.focusPicker(row);
        }
        screen.addRailWidget(Button.builder(Component.literal("<"), ignored -> { recipientPage--; screen.rebuildRailWidgets(); })
            .bounds(x, bottom - 64, 30, 20).build()).active = recipientPage > 0;
        screen.addRailWidget(Button.builder(Component.literal(">"), ignored -> { recipientPage++; screen.rebuildRailWidgets(); })
            .bounds(x + w - 30, bottom - 64, 30, 20).build()).active = start + count < filtered.size();
        var selection = Component.translatable("screen.veiled.recipient.selected", selected == null
            ? Component.translatable("screen.veiled.recipient.none") : Component.literal(selected.name()));
        var confirm = screen.addRailWidget(Button.builder(Component.translatable("screen.veiled.recipient.confirm").append(": ")
            .append(selection), ignored -> {
            if (eligibleRecipients().stream().noneMatch(candidate -> candidate.id().equals(selectedRecipient))) return;
            request.send(action, selectedRecipient, null);
            screen.rebuildRailWidgets();
        }).bounds(x, bottom - 42, w, 20).build());
        confirm.setTooltip(Tooltip.create(selection));
        confirm.active = selected != null;
        screen.addRailWidget(Button.builder(Component.translatable("gui.cancel"), ignored -> {
            cancel.run();
            screen.rebuildRailWidgets();
        }).bounds(x, bottom - 20, w, 20).build());
    }

}
