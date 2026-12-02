package net.methanium.veiled.client.onboarding;

import java.util.Locale;
import net.methanium.veiled.client.screen.setup.room.RoomNavigation;
import net.methanium.veiled.client.session.ClientRoomSession;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class OnboardingSettingsScreen extends Screen {
    private static final String[] PREFERENCES = {
        "enabled", "subtitlesEnabled", "recordedNarrationEnabled", "narrationEnabled", "guidedNavigationEnabled"
    };
    private final Screen parent;
    private final ClientRoomSession.Token connection = ClientRoomSession.token();
    private OnboardingProgress.Status status;

    public OnboardingSettingsScreen(Screen parent) {
        super(Component.translatable("onboarding.veiled.settings"));
        this.parent = parent;
    }

    @Override protected void init() {
        int panel = Math.max(1, Math.min(430, width - 16));
        int left = (width - panel) / 2;
        int half = Math.max(1, (panel - 4) / 2);
        status = OnboardingTriggers.PROGRESS.status();
        int y = 44;
        for (int i = 0; i < PREFERENCES.length; i++) {
            String setting = PREFERENCES[i];
            var button = addRenderableWidget(Button.builder(label(setting), ignored -> {
                ClientOnboarding.preference(setting, !ClientOnboarding.preference(setting));
                rebuildWidgets();
            }).bounds(left + (i % 2) * (half + 4), y + (i / 2) * 24, half, 20).build());
            button.active = status != OnboardingProgress.Status.LOADING && status != OnboardingProgress.Status.READ_ONLY;
        }
        y += 72;
        addRenderableWidget(Button.builder(Component.translatable("onboarding.veiled.help"), ignored ->
            ClientOnboarding.openHelp(this, null)).bounds(left, y, half, 20).build());
        var replay = addRenderableWidget(Button.builder(Component.translatable("onboarding.veiled.replay"), ignored -> {
            ClientOnboarding.requestReplay();
            onClose();
        }).bounds(left + half + 4, y, half, 20).build());
        replay.active = ClientOnboarding.replayAvailable(parent);
        if (!replay.active) replay.setTooltip(Tooltip.create(Component.translatable("onboarding.veiled.replay_unavailable")));
        y += 24;
        var reset = addRenderableWidget(Button.builder(Component.translatable("onboarding.veiled.reset"), ignored -> {
            var confirm = new ConfirmScreen(confirmed -> {
                if (confirmed) ClientOnboarding.resetProgress();
                RoomNavigation.back(connection.equals(ClientRoomSession.token()) ? this : null);
            }, Component.translatable("onboarding.veiled.reset"), Component.translatable("onboarding.veiled.reset_confirm"));
            RoomNavigation.openChild(confirm);
        }).bounds(left, y, half, 20).build());
        reset.active = status != OnboardingProgress.Status.LOADING;
        addRenderableWidget(Button.builder(Component.translatable("gui.back"), ignored -> onClose())
            .bounds(left + half + 4, y, half, 20).build());
    }

    @Override public void tick() {
        if (status != OnboardingTriggers.PROGRESS.status()) rebuildWidgets();
    }

    private Component label(String setting) {
        return Component.translatable("onboarding.veiled.preference", Component.translatable("onboarding.veiled." + setting),
            Component.translatable(ClientOnboarding.preference(setting) ? "options.on" : "options.off"));
    }

    @Override public void onClose() {
        RoomNavigation.back(connection.equals(ClientRoomSession.token()) ? parent : null);
    }

    @Override public boolean isPauseScreen() { return false; }

    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        net.methanium.veiled.client.screen.VeiledScreenText.title(graphics, font, title, width);
        var progress = Component.translatable("onboarding.veiled.persistence." + status.name().toLowerCase(Locale.ROOT));
        graphics.centeredText(font, progress, width / 2, 29, 0xFFD0D0D0);
        Component message = OnboardingTriggers.PROGRESS.resetFailed() ? Component.translatable("onboarding.veiled.reset_failed")
            : !ClientOnboarding.shortcutAvailable() ? Component.translatable("onboarding.veiled.shortcut_conflict") : null;
        if (message == null) return;
        int y = 169;
        for (var line : font.split(message, Math.max(1, width - 16))) {
            graphics.text(font, line, Math.max(8, (width - font.width(line)) / 2), y, 0xFFFFB38A, false);
            y += font.lineHeight;
        }
    }
}
