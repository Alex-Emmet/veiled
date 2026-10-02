package net.methanium.veiled.client.screen;

import java.util.List;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.network.payload.ApplyRosterPresetPayload;
import net.methanium.veiled.network.view.RosterPresetOptionView;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class RosterPresetScreen extends Screen {
    private final Screen parent;
    private final List<RosterPresetOptionView> presets;
    public RosterPresetScreen(Screen parent, List<RosterPresetOptionView> presets) {
        super(Component.translatable("screen.veiled.roster_setup.apply_preset"));
        this.parent = parent;
        this.presets = List.copyOf(presets);
    }
    @Override protected void init() {
        int y = height / 2 - presets.size() * 12;
        for (var preset : presets) {
            Button button = Button.builder(Component.literal(preset.id()), ignored -> {
                ClientPlayNetworking.send(new ApplyRosterPresetPayload(preset.id()));
                minecraft.gui.setScreen(parent);
            }).bounds(width / 2 - 100, y, 200, 20).build();
            button.active = preset.supportsCurrentPlayerCount();
            addRenderableWidget(button);
            y += 24;
        }
        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back"), ignored -> minecraft.gui.setScreen(parent))
            .bounds(width / 2 - 100, height - 30, 200, 20).build());
    }

    @Override
    public void extractRenderState(net.minecraft.client.gui.GuiGraphicsExtractor graphics,
            int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        VeiledScreenText.title(graphics, font, title, width);
    }

    @Override
    public void onClose() { minecraft.gui.setScreen(parent); }
}
