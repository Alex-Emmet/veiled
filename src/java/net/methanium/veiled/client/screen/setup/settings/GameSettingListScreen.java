package net.methanium.veiled.client.screen.setup.settings;

import java.util.function.Predicate;
import net.methanium.veiled.client.screen.setup.dashboard.SetupDashboardModel;
import net.methanium.veiled.client.screen.setup.dashboard.SetupLayout;
import net.methanium.veiled.client.screen.setup.dashboard.SetupScreen;
import net.methanium.veiled.client.screen.setup.room.RoomPageHost;
import net.methanium.veiled.client.screen.widgets.UiRect;
import net.methanium.veiled.client.setup.ClientSetupOperations;
import net.methanium.veiled.config.settings.GameSettingDefinition;
import net.methanium.veiled.config.settings.GameSettingSection;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public class GameSettingListScreen extends SetupScreen implements GameSettingsViewConsumer {
    protected final GameSettingDraft draft = SetupDashboardModel.get().settingsDraft();
    private final GameSettingsPage page;
    private Button apply;

    public GameSettingListScreen(Screen back, Component title, Predicate<GameSettingDefinition> filter) {
        this(back, title, new GameSettingsPage(filter));
    }

    protected GameSettingListScreen(Screen back, Component title, GameSettingsPage page) {
        super(back, title);
        this.page = page;
    }

    public static GameSettingListScreen timing(Screen back) { return section(back, GameSettingSection.TIMING, "timing"); }
    public static GameSettingListScreen rules(Screen back) { return section(back, GameSettingSection.MATCH_RULES, "rules"); }
    public static GameSettingListScreen section(Screen back, GameSettingSection section, String title) {
        return new GameSettingListScreen(back, Component.translatable("screen.veiled.settings." + title),
            new GameSettingsPage(section, null));
    }
    public GameSettingListScreen highlight(String id) { page.highlight(id); return this; }
    @Override public void refreshFromView() { page.refresh(); }
    @Override public void refreshFromGameSettings() { page.refresh(); }
    public void refresh() { page.refresh(); }

    @Override protected void init() {
        page.mount(new RoomPageHost(this, this::addRenderableWidget, this::removeWidget, new UiRect(0, 30, width, Math.max(30, height - 32))));
        int x = SetupLayout.left(width), w = SetupLayout.contentWidth(width);
        apply = addRenderableWidget(Button.builder(Component.translatable("screen.veiled.game_settings.apply"), button -> {
            if (ClientSetupOperations.awaitingAcknowledgment()) ClientSetupOperations.retry();
            else SetupDashboardModel.get().apply();
            updateApply();
        }).bounds(x, SetupLayout.footerY(height), (w - 6) / 2, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back"), button -> onClose())
            .bounds(x + (w + 6) / 2, SetupLayout.footerY(height), (w - 6) / 2, 20).build());
        updateApply();
    }

    private void updateApply() {
        if (apply == null) return;
        boolean retry = ClientSetupOperations.awaitingAcknowledgment();
        apply.setMessage(Component.translatable(retry ? "screen.veiled.setup.retry_apply" : "screen.veiled.game_settings.apply"));
        apply.active = retry || SetupDashboardModel.get().canApply();
    }

    @Override public void tick() { super.tick(); page.tick(); updateApply(); }
    @Override public void onClose() { goBack(); }
    @Override public boolean keyPressed(net.minecraft.client.input.KeyEvent event) {
        if (minecraft.options.keyInventory.matches(event)) {
            if (getFocused() instanceof net.minecraft.client.gui.components.EditBox field) return field.keyPressed(event);
            onClose(); return true;
        }
        return super.keyPressed(event);
    }
    @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        return y >= 30 && y < height - 32 && page.scroll(vertical) || super.mouseScrolled(x, y, horizontal, vertical);
    }
    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        page.extractContent(graphics, mouseX, mouseY);
    }
}
