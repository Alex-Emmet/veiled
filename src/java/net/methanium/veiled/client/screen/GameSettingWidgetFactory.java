package net.methanium.veiled.client.screen;

import java.util.function.Consumer;
import net.methanium.veiled.config.GameSettingDefinition;
import net.methanium.veiled.config.GameSettingType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;

final class GameSettingWidgetFactory {
    private GameSettingWidgetFactory() {}

    interface SettingValueEditor {
        String value();
        boolean valid();
        AbstractWidget widget();
        default void setEnabled(boolean enabled) { widget().active = enabled; }
    }

    static boolean validInput(GameSettingDefinition definition, String raw) {
        try {
            Object parsed = definition.parse(raw);
            return !(parsed instanceof Double number) || Double.isFinite(number);
        } catch (RuntimeException invalid) { return false; }
    }

    static SettingValueEditor create(GameSettingDefinition definition, String initialValue, int x, int y, int width,
            Consumer<String> onChange) {
        if (definition.type() == GameSettingType.BOOLEAN) {
            return new SettingValueEditor() {
                private String value = initialValue;
                private final Button widget = Button.builder(label(), button -> {
                    value = Boolean.toString(!Boolean.parseBoolean(value));
                    button.setMessage(label());
                    onChange.accept(value);
                }).bounds(x, y, width, 20).build();
                private Component label() {
                    return Component.translatable(Boolean.parseBoolean(value)
                        ? "screen.veiled.settings.enabled" : "screen.veiled.settings.disabled");
                }
                { GameSettingText.tooltip(definition).ifPresent(text -> widget.setTooltip(Tooltip.create(text))); }
                public String value() { return value; }
                public boolean valid() { return validInput(definition, value); }
                public AbstractWidget widget() { return widget; }
            };
        }
        if (definition.type() == GameSettingType.CHOICE) {
            return new SettingValueEditor() {
                private String value = initialValue;
                private final Button widget = Button.builder(label(), button -> {
                    var choices = definition.allowedValues();
                    value = choices.get((choices.indexOf(value) + 1) % choices.size());
                    button.setMessage(label());
                    onChange.accept(value);
                }).bounds(x, y, width, 20).build();
                private Component label() { return GameSettingText.choice(definition, value); }
                { GameSettingText.tooltip(definition).ifPresent(text -> widget.setTooltip(Tooltip.create(text))); }
                public String value() { return value; }
                public boolean valid() { return validInput(definition, value); }
                public AbstractWidget widget() { return widget; }
            };
        }
        var field = new EditBox(Minecraft.getInstance().font, x, y, width, 20,
            Component.translatable(GameSettingText.labelKey(definition)));
        field.setMaxLength(256);
        field.setValue(initialValue);
        field.setResponder(onChange);
        GameSettingText.tooltip(definition).ifPresent(text -> field.setTooltip(Tooltip.create(text)));
        return new SettingValueEditor() {
            public String value() { return field.getValue(); }
            public boolean valid() { return validInput(definition, value()); }
            public AbstractWidget widget() { return field; }
        };
    }
}
