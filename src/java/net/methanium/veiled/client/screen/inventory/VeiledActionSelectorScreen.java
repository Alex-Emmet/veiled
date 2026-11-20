package net.methanium.veiled.client.screen.inventory;

import net.methanium.veiled.client.screen.*;

import java.util.List;
import java.util.function.Supplier;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** A presentation-only selector. The parent retains all decision state. */
final class VeiledActionSelectorScreen extends Screen implements LiveVeiledScreen {
    record Control(Component label, Component tooltip, boolean enabled, Runnable action,
            java.util.Set<String> topics, java.util.UUID subjectHandle, ActionButtonOperation operation,
            boolean limited, boolean ability, boolean prompt) {
        Control(Component label, Component tooltip, boolean enabled, Runnable action) {
            this(label, tooltip, enabled, action, java.util.Set.of(), null, null, false, false, false);
        }
        Control { topics = java.util.Set.copyOf(topics); }
    }
    private record Displayed(Button button, Control control) {}
    private final java.util.List<Displayed> displayed = new java.util.ArrayList<>();
    private final VeiledScreen parent;
    private final Supplier<List<List<Control>>> controls;
    private int page;
    private int pageCount;

    VeiledActionSelectorScreen(VeiledScreen parent, Supplier<List<List<Control>>> controls) {
        super(Component.translatable("gui.veiled.actions"));
        this.parent = parent;
        this.controls = controls;
    }

    @Override protected void init() {
        displayed.clear();
        var entries = controls.get();
        var paginated = VeiledActionLayout.paginate(entries, Math.max(40, height - 90),
            group -> group.size() * VeiledActionLayout.ACTION_HEIGHT);
        int pages = Math.max(1, paginated.size());
        pageCount = pages;
        page = Math.clamp(page, 0, pages - 1);
        int buttonWidth = Math.min(300, width - 16);
        int x = (width - buttonWidth) / 2;
        int y = 36;
        if (!paginated.isEmpty()) for (var group : paginated.get(page)) {
            for (var entry : group) {
                var button = addRenderableWidget(Button.builder(entry.label(), ignored -> {
                    minecraft.gui.setScreen(parent);
                    entry.action().run();
                }).bounds(x, y, buttonWidth, 20).build());
                button.active = entry.enabled();
                button.setTooltip(Tooltip.create(entry.tooltip()));
                displayed.add(new Displayed(button, entry));
                y += VeiledActionLayout.ACTION_HEIGHT;
            }
            y += VeiledActionLayout.ACTION_GAP;
        }
        if (page > 0) addRenderableWidget(Button.builder(Component.translatable("gui.veiled.previous"), ignored -> {
            page--; rebuildWidgets();
        }).bounds(x, height - 48, 70, 20).build());
        if (page + 1 < pages) addRenderableWidget(Button.builder(Component.translatable("gui.veiled.next"), ignored -> {
            page++; rebuildWidgets();
        }).bounds(x + buttonWidth - 70, height - 48, 70, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.back"), ignored -> onClose())
            .bounds(x, height - 24, buttonWidth, 20).build());
    }

    @Override public void refreshFromView() { parent.refreshFromView(); rebuildWidgets(); }
    @Override public void actionRejected(String action) { parent.actionRejected(action); rebuildWidgets(); }
    @Override public void onClose() { minecraft.gui.setScreen(parent); }
    @Override public boolean isPauseScreen() { return false; }
    @Override public void extractRenderState(net.minecraft.client.gui.GuiGraphicsExtractor graphics, int x, int y, float delta) {
        super.extractRenderState(graphics, x, y, delta);
        VeiledScreenText.title(graphics, font, Component.translatable("gui.veiled.action_page", page + 1, pageCount), width);
        var topics = new java.util.LinkedHashSet<String>();
        var limitedHandles = new java.util.HashSet<java.util.UUID>();
        boolean ability = false, prompt = false;
        var view = net.methanium.veiled.client.session.ClientGameState.view();
        for (var item : displayed) {
            if (!item.button().visible) continue;
            if (view != null && item.control().ability()) {
                var handle = item.control().subjectHandle();
                if (view.abilities().stream().anyMatch(choice -> choice.instanceId().equals(handle) && choice.selectionLocked()))
                    net.methanium.veiled.client.onboarding.OnboardingExposure.participantTopic(this, "ability.locked", handle);
            }
            if (!item.button().active) continue;
            topics.addAll(item.control().topics());
            ability |= item.control().ability();
            prompt |= item.control().prompt();
            if (item.control().limited() && item.control().subjectHandle() != null) limitedHandles.add(item.control().subjectHandle());
            if (item.control().limited() && item.control().subjectHandle() != null
                    && net.methanium.veiled.client.onboarding.OnboardingActionConcepts.tooltipVisible(item.button()))
                net.methanium.veiled.client.onboarding.OnboardingExposure.limitedAbilityVisible(item.control().subjectHandle());
        }
        if (!displayed.isEmpty()) {
            int left = displayed.stream().mapToInt(item -> item.button().getX()).min().orElse(0);
            int top = displayed.stream().mapToInt(item -> item.button().getY()).min().orElse(0);
            int right = displayed.stream().mapToInt(item -> item.button().getRight()).max().orElse(left);
            int bottom = displayed.stream().mapToInt(item -> item.button().getBottom()).max().orElse(top);
            net.methanium.veiled.client.onboarding.OnboardingActionConcepts.selectorVisible(this, topics, ability, prompt, limitedHandles,
                new net.methanium.veiled.client.screen.widgets.UiRect(left, top, right, bottom));
        }
    }
}
