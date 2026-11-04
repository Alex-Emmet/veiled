package net.methanium.veiled.client.screen;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.client.ClientGameSettingsState;
import net.methanium.veiled.config.GameSettingDefinition;
import net.methanium.veiled.config.GameSettingSection;
import net.methanium.veiled.network.payload.setup.ApplyGameSettingOverridesPayload;
import net.methanium.veiled.network.payload.setup.ClearAllGameSettingOverridesPayload;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class SetupGameSettingsScreen extends GameSettingListScreen {
    private static final GameSettingSection[] SECTIONS = { GameSettingSection.TIMING, GameSettingSection.MATCH_RULES,
        GameSettingSection.MOVEMENT, GameSettingSection.PRESENTATION, GameSettingSection.PROMPTS, GameSettingSection.VOICE };
    private GameSettingSection selectedSection;
    public SetupGameSettingsScreen(Screen back) { this(back, GameSettingSection.TIMING, null); }
    public SetupGameSettingsScreen(Screen back, GameSettingSection section, String highlightedSettingId) {
        super(back, Component.translatable("screen.veiled.setup.game_settings"), key -> false);
        selectedSection = section; highlight(highlightedSettingId);
    }
    @Override protected boolean includes(GameSettingDefinition key) {
        return key.ownerRoleId().isEmpty() && key.section() == selectedSection;
    }
    @Override protected void addCategoryControls() {
        int x = SetupLayout.left(width), w = SetupLayout.contentWidth(width);
        addRenderableWidget(Button.builder(Component.literal("<"), ignored -> changeSection(-1)).bounds(x, 30, 24, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.setup.section." + selectedSection.name().toLowerCase(java.util.Locale.ROOT)),
            ignored -> changeSection(1)).bounds(x + 28, 30, w - 56, 20).build());
        addRenderableWidget(Button.builder(Component.literal(">"), ignored -> changeSection(1)).bounds(x + w - 24, 30, 24, 20).build());
    }
    private void changeSection(int delta) {
        int current = java.util.Arrays.asList(SECTIONS).indexOf(selectedSection);
        selectedSection = SECTIONS[Math.floorMod(current + delta, SECTIONS.length)]; categoryChanged();
    }
    @Override protected void addResetControls() {
        int x = SetupLayout.left(width), w = SetupLayout.contentWidth(width);
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.setup.reset_category"), ignored ->
            minecraft.gui.setScreen(new SetupConfirmScreen(this, Component.translatable("screen.veiled.setup.reset_category_confirm"), () -> {
                var changes = entries().stream().filter(entry -> entry.overridden() || draft.changing(entry.id()))
                    .map(entry -> new ApplyGameSettingOverridesPayload.Change(entry.id(), true, "")).toList();
                draft.discard(entries());
                if (!changes.isEmpty()) ClientPlayNetworking.send(new ApplyGameSettingOverridesPayload(changes));
                refresh();
            }))).bounds(x, height - 54, (w - 6) / 2, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.setup.reset_all"), ignored ->
            minecraft.gui.setScreen(new SetupConfirmScreen(this, Component.translatable("screen.veiled.setup.reset_all_confirm"), () -> {
                var view = ClientGameSettingsState.view();
                if (view != null) draft.discard(view.settings());
                ClientPlayNetworking.send(new ClearAllGameSettingOverridesPayload()); refresh();
            }))).bounds(x + (w + 6) / 2, height - 54, (w - 6) / 2, 20).build());
    }
}
