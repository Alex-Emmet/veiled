package net.methanium.veiled.client.atmosphere;

import java.text.NumberFormat;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

public final class RendererAppearanceScreen extends Screen {
    public static final String IRIS_SCREEN_ID = "veiled.renderer.appearance";

    private final Screen parent;
    private RendererPreferencesStore.Status status;

    public RendererAppearanceScreen(Screen parent) {
        super(Component.translatable("screen." + IRIS_SCREEN_ID));
        this.parent = parent;
    }

    @Override protected void init() {
        status = RendererPreferencesStore.status();
        int panelWidth = Math.min(256, width - 16);
        int left = (width - panelWidth) / 2;
        int y = Math.max(32, height / 2 - 42);
        for (var setting : RendererRuntimeSetting.values()) {
            var slider = new ParameterSlider(left, y, panelWidth, setting);
            slider.active = RendererPreferencesStore.ready();
            addRenderableWidget(slider);
            y += 22;
        }
        addRenderableWidget(Button.builder(Component.translatable("gui.done"), ignored -> onClose())
            .bounds(left, y + 3, panelWidth, 20).build());
    }

    @Override public void tick() {
        if (status != RendererPreferencesStore.status()) rebuildWidgets();
    }

    @Override public void onClose() {
        minecraft.gui.setScreen(parent);
    }

    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        int top = Math.max(32, height / 2 - 42);
        graphics.centeredText(font, title, width / 2, top - 26, 0xFFFFFFFF);
        var message = switch (status) {
            case LOADING -> "loading";
            case READY -> null;
            case READ_ONLY -> "load_failed";
        };
        if (message != null) {
            graphics.centeredText(font, Component.translatable("screen.veiled.renderer." + message),
                width / 2, top - 13, 0xFFD0D0D0);
        }
    }

    private static final class ParameterSlider extends AbstractSliderButton {
        private final RendererRuntimeSetting setting;

        ParameterSlider(int x, int y, int width, RendererRuntimeSetting setting) {
            super(x, y, width, 20, Component.empty(),
                (double) setting.allowed().indexOf(ClientRendererParameters.snapshot().value(setting))
                    / (setting.allowed().size() - 1));
            this.setting = setting;
            updateMessage();
        }

        private int selected() {
            return setting.allowed().get((int) Math.round(value * (setting.allowed().size() - 1)));
        }

        @Override public boolean keyPressed(KeyEvent event) {
            double before = value;
            int index = setting.allowed().indexOf(selected());
            if (!super.keyPressed(event)) return false;

            if (value != before) {
                int last = setting.allowed().size() - 1;
                int next = Math.clamp(index + (event.isLeft() ? -1 : 1), 0, last);
                setValue((double) next / last);
            }
            return true;
        }

        @Override protected void updateMessage() {
            var label = Component.translatable("screen.veiled.renderer." + setting.name());
            if (setting.unit() == RendererRuntimeSetting.Unit.TEXELS) {
                var language = Minecraft.getInstance().getLanguageManager().getSelected();
                var number = NumberFormat.getNumberInstance(Locale.forLanguageTag(language.replace('_', '-')));
                setMessage(Component.translatable("screen.veiled.renderer.texels", label, number.format(selected() / 100.0)));
            } else {
                setMessage(Component.translatable("screen.veiled.renderer.percentage", label, selected()));
            }
        }

        @Override protected void applyValue() {
            RendererPreferencesStore.set(setting, selected());
        }
    }
}
