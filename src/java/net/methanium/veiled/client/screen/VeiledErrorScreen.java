package net.methanium.veiled.client.screen;

import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.client.hud.ClientUiState;
import net.methanium.veiled.client.hud.VeiledErrorRenderer;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

/** Personal acknowledgement never changes the authoritative validation report. */
public final class VeiledErrorScreen extends Screen {
    private final Screen parent;
    private long selectedId;
    private int offset;
    private int knownCount;
    private final List<FormattedCharSequence> lines = new ArrayList<>();

    public VeiledErrorScreen(Screen parent) {
        super(Component.translatable("hud.veiled.notification.open"));
        this.parent = parent;
        var notice = ClientUiState.lastError();
        selectedId = notice == null ? 0 : notice.id();
    }

    public long selectedNoticeId() { return selectedId; }

    @Override protected void init() { rebuild(); }

    private void rebuild() {
        clearWidgets();
        lines.clear();
        var errors = ClientUiState.errors();
        knownCount = errors.size();
        var selected = errors.stream().filter(error -> error.id() == selectedId).findFirst()
            .orElse(errors.isEmpty() ? null : errors.getFirst());
        int contentWidth = Math.max(1, width - 32);
        if (selected != null) {
            selectedId = selected.id();
            lines.addAll(VeiledErrorRenderer.lines(font, selected, contentWidth));
            long dismissId = selected.id();
            addRenderableWidget(VeiledErrorRenderer.dismissButton(dismissId, width / 2 + 2, height - 28,
                Math.max(1, Math.min(140, width / 2 - 10)), () -> {
                offset = 0;
                if (ClientUiState.errorCount() == 0) onClose(); else rebuild();
            }));
            int index = errors.indexOf(selected);
            addRenderableWidget(Button.builder(Component.translatable("hud.veiled.notification.next"), ignored -> {
                selectedId = errors.get((index + 1) % errors.size()).id();
                offset = 0;
                rebuild();
            }).bounds(8, height - 52, Math.min(140, width / 2 - 10), 20).build());
            addRenderableWidget(Button.builder(Component.translatable("hud.veiled.notification.previous"), ignored -> {
                selectedId = errors.get(Math.floorMod(index - 1, errors.size())).id();
                offset = 0;
                rebuild();
            }).bounds(width / 2 + 2, height - 52, Math.min(140, width / 2 - 10), 20).build());
        }
        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back"), ignored -> onClose())
            .bounds(8, height - 28, Math.min(140, width / 2 - 10), 20).build());
    }

    @Override public void tick() {
        // New arrivals remain in the inbox without changing the selected acknowledgement target.
        if (knownCount != ClientUiState.errorCount()
                || ClientUiState.errors().stream().noneMatch(error -> error.id() == selectedId)) rebuild();
    }

    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        graphics.fill(8, 8, width - 8, height - 60, 0xF0501616);
        graphics.enableScissor(16, 16, width - 16, height - 88);
        int y = 16 - offset;
        for (var line : lines) {
            graphics.text(font, line, 16, y, 0xFFFFFFFF, false);
            y += font.lineHeight + 2;
        }
        graphics.disableScissor();
        var errors = ClientUiState.errors();
        int index = java.util.stream.IntStream.range(0, errors.size()).filter(i -> errors.get(i).id() == selectedId).findFirst().orElse(0);
        graphics.text(font, Component.translatable("hud.veiled.notification.position", index + 1, errors.size()),
            16, height - 76, 0xFFFFFFFF, false);
        if (selectedId != 0 && !lines.isEmpty() && height > 104)
            net.methanium.veiled.client.onboarding.OnboardingExposure.participantTopic(this, "error.inbox", selectedId);
    }

    @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        offset = Math.max(0, Math.min(Math.max(0, lines.size() * (font.lineHeight + 2) - (height - 104)),
            offset - (int) (vertical * 20)));
        return true;
    }

    @Override public boolean isPauseScreen() { return false; }
    @Override public void onClose() { minecraft.gui.setScreen(parent); }
}
