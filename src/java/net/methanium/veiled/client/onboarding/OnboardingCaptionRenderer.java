package net.methanium.veiled.client.onboarding;

import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.client.MenuInputCapture;
import net.methanium.veiled.client.onboarding.OnboardingAnchors.Id;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.MultiLineEditBox;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.events.ContainerEventHandler;
import net.minecraft.client.gui.screens.Screen;
import net.methanium.veiled.client.screen.widgets.UiRect;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.network.chat.Component;

final class OnboardingCaptionRenderer {
    private static final int MIN_READING_TICKS = 100;
    private static final int MAX_READING_TICKS = 360;

    private OnboardingCaptionRenderer() {}

    static void render(OnboardingRuntime runtime, Minecraft client, GuiGraphicsExtractor graphics, KeyMapping skip,
            OnboardingCaptionControls controls, int mouseX, int mouseY, float delta) {
        if (runtime == null || !OnboardingPolicy.visible(client)) return;
        long viewport = ((long) graphics.guiWidth() << 32) | graphics.guiHeight();
        if (runtime.viewportRevision != viewport) {
            runtime.viewportRevision = viewport;
            runtime.layoutDeferred.clear();
        }
        var screen = client.gui.screen();
        var protectedBounds = protectedBounds(runtime, screen, graphics);
        if (!runtime.layoutProtection.equals(protectedBounds)) {
            runtime.layoutProtection = protectedBounds;
            runtime.layoutDeferred.clear();
        }
        if (runtime.active == null || !ClientOnboarding.activeCurrent(runtime, client) || runtime.resourceGeneration != OnboardingTracks.generation()) return;
        boolean subtitles = OnboardingTriggers.PROGRESS.preference("subtitlesEnabled");
        if (!runtime.audioAttempted) {
            runtime.audioAttempted = true;
            var sound = OnboardingTracks.sound(runtime.active, client);
            if (sound != null && OnboardingTriggers.PROGRESS.preference("recordedNarrationEnabled"))
                runtime.playback = runtime.narration.play(runtime.audioLease(), sound);
        }
        if (!subtitles) {
            if (runtime.playback == null) runtime.layoutFailed = true;
            return;
        }
        var emphasis = anchors(runtime, client);
        var exclusions = new ArrayList<>(protectedBounds);
        exclusions.addAll(emphasis);
        var text = OnboardingTracks.text(runtime.active, client);
        var shortcut = controls == null && OnboardingShortcutPolicy.available(skip)
            ? Component.translatable("onboarding.veiled.skip", skip.getTranslatedKeyMessage()) : null;
        int minimumWidth = controls == null ? 1 : controls.minimumCardWidth(client.font);
        int width = Math.min(Math.max(420, minimumWidth), graphics.guiWidth() - 16);
        int narrowWidth = Math.max(Math.max(240, minimumWidth), width * 3 / 4);
        boolean topFirst = screen instanceof ChatScreen || screen == null || MenuInputCapture.captured(screen);
        List<net.minecraft.util.FormattedCharSequence> lines = List.of();
        List<net.minecraft.util.FormattedCharSequence> shortcutLines = List.of();
        UiRect card = null;
        while (width >= minimumWidth) {
            lines = client.font.split(text, Math.max(1, width - 16));
            shortcutLines = shortcut == null ? List.of() : client.font.split(shortcut, Math.max(1, width - 16));
            int height = (lines.size() + shortcutLines.size()) * client.font.lineHeight + (controls == null ? 12 : 34);
            card = OnboardingCaptionLayout.place(graphics.guiWidth(), graphics.guiHeight(), width, height, topFirst, exclusions);
            if (card != null || narrowWidth >= width) break;
            width = narrowWidth;
        }
        if (card == null) {
            runtime.rendered = false;
            runtime.anchors.captionTick = 0;
            if (runtime.playback == null) runtime.layoutFailed = true;
            return;
        }
        graphics.nextStratum();
        emphasis.forEach(bounds -> OnboardingSpotlight.outline(graphics, bounds));
        graphics.fill(card.left(), card.top(), card.right(), card.bottom(), 0xE0101010);
        int y = card.top() + 6;
        for (var line : lines) {
            graphics.text(client.font, line, card.left() + 8, y, 0xFFFFFFFF, false);
            y += client.font.lineHeight;
        }
        for (var line : shortcutLines) {
            graphics.text(client.font, line, card.left() + 8, y, 0xFFCCCCCC, false);
            y += client.font.lineHeight;
        }
        if (controls != null) {
            controls.extract(runtime, graphics, card, mouseX, mouseY, delta);
            runtime.controls = controls;
        }
        if (runtime.narratedGeneration != runtime.presentationGeneration) {
            runtime.narratedGeneration = runtime.presentationGeneration;
            if (runtime.active.equals("observer.portal")) OnboardingTriggers.PROGRESS.presented(runtime.active);
            if (runtime.playback == null && OnboardingTriggers.PROGRESS.preference("narrationEnabled"))
                client.getNarrator().saySystemNow(text);
        }
        int words = text.getString().split("\\s+").length;
        runtime.readingBudget = Math.clamp(words * 6, MIN_READING_TICKS, MAX_READING_TICKS);
        runtime.lastPresented = runtime.active;
        runtime.lastPresentedScope = runtime.activeScope;
        runtime.anchors.captionTick = runtime.exposures.tickCount;
        runtime.rendered = true;
    }

    private static List<UiRect> protectedBounds(OnboardingRuntime runtime, Screen screen, GuiGraphicsExtractor graphics) {
        var bounds = new ArrayList<UiRect>();
        for (var id : List.of(Id.ACTIONS, Id.SELF_SEAT, Id.TARGET, Id.SELECTOR, Id.ROLE_LINK))
            bounds.addAll(runtime.anchors.bounds(id, screen));
        if (screen == null) {
            bounds.add(new UiRect(0, Math.max(0, graphics.guiHeight() - 80), graphics.guiWidth(), graphics.guiHeight()));
            bounds.add(new UiRect(0, 0, graphics.guiWidth(), 38));
            return bounds;
        }
        var screens = new java.util.ArrayDeque<ContainerEventHandler>();
        screens.push(screen);
        while (!screens.isEmpty()) {
            for (var child : screens.pop().children()) {
                if (child instanceof ContainerEventHandler container) screens.push(container);
                if (child instanceof AbstractWidget widget && widget.visible
                        && (widget.isFocused() || widget instanceof EditBox || widget instanceof MultiLineEditBox)) {
                    bounds.add(new UiRect(widget.getX(), widget.getY(), widget.getRight(), widget.getBottom()));
                }
            }
        }
        return bounds;
    }

    private static List<UiRect> anchors(OnboardingRuntime runtime, Minecraft client) {
        var registry = runtime.anchors;
        var screen = client.gui.screen();
        var result = new ArrayList<UiRect>();
        String clip = runtime.active;
        if (clip.equals("role.read")) result.addAll(registry.bounds(Id.ROLE_LINK, screen));
        if (clip.equals("ability.find")) result.addAll(registry.bounds(Id.SELECTOR, screen));
        if (clip.equals("inventory.seats")) result.addAll(registry.bounds(Id.SEATS, screen));
        if (clip.startsWith("vote.") || clip.equals("meeting.early_end") || clip.equals("inventory.seats"))
            result.addAll(registry.bounds(Id.SELF_SEAT, screen));
        if (clip.equals("book.open")) result.addAll(registry.bounds(Id.BOOK, screen));
        if (clip.startsWith("target.")) result.addAll(registry.bounds(Id.TARGET, screen));
        if (clip.startsWith("ability.") || clip.equals("prompt.new")) result.addAll(registry.bounds(Id.ACTIONS, screen));
        return result;
    }
}
