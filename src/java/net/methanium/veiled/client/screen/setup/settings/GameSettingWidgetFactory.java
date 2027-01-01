package net.methanium.veiled.client.screen.setup.settings;

import java.util.function.Consumer;
import java.util.function.Function;
import java.util.List;
import net.methanium.veiled.client.screen.widgets.CyclingControl;
import net.methanium.veiled.client.screen.widgets.UiRect;
import net.methanium.veiled.config.settings.GameSettingDefinition;
import net.methanium.veiled.config.settings.GameSettingType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;

public final class GameSettingWidgetFactory {
    private GameSettingWidgetFactory() {}

    public interface SettingValueEditor {
        String value();
        boolean valid();
        AbstractWidget widget();
        void syncFromModel(String value);
        default void setEnabled(boolean enabled) { widget().active = enabled; }
    }

    public static boolean validInput(GameSettingDefinition definition, String raw) {
        try {
            Object parsed = definition.parse(raw);
            return !(parsed instanceof Double number) || Double.isFinite(number);
        } catch (RuntimeException invalid) { return false; }
    }

    public static SettingValueEditor create(GameSettingDefinition definition, String initialValue, int x, int y, int width,
            Consumer<String> onChange) {
        var bounds = new UiRect(x, y, x + width, y + 20);
        if (definition.type() == GameSettingType.BOOLEAN) {
            return new CyclingEditor<>(definition, initialValue, List.of(false, true), Boolean::parseBoolean,
                Object::toString, selected -> Component.translatable(selected
                    ? "screen.veiled.settings.enabled" : "screen.veiled.settings.disabled"), onChange, bounds);
        }
        if (definition.type() == GameSettingType.CHOICE) {
            if (definition.allowedValues().isEmpty()) {
                var unavailable = Button.builder(Component.translatable("screen.veiled.settings.no_choices"), button -> {})
                    .bounds(x, y, width, 20).build();
                unavailable.active = false;
                return new SettingValueEditor() {
                    private String currentValue = initialValue;
                    public String value() { return currentValue; }
                    public void syncFromModel(String value) { currentValue = value; }
                    public boolean valid() { return false; }
                    public AbstractWidget widget() { return unavailable; }
                    @Override public void setEnabled(boolean enabled) { unavailable.active = false; }
                };
            }
            return new CyclingEditor<>(definition, initialValue, definition.allowedValues(), Function.identity(),
                Function.identity(), selected -> GameSettingText.choice(definition, selected), onChange, bounds);
        }
        var field = new EditBox(Minecraft.getInstance().font, x, y, width, 20,
            Component.translatable(GameSettingText.labelKey(definition)));
        field.setMaxLength(256);
        field.setValue(initialValue);
        GameSettingText.tooltip(definition).ifPresent(text -> field.setTooltip(Tooltip.create(text)));
        return new TextEditor(definition, field, onChange);
    }

    private static final class TextEditor implements SettingValueEditor {
        private final GameSettingDefinition definition;
        private final EditBox field;
        private boolean syncing;

        TextEditor(GameSettingDefinition definition, EditBox field, Consumer<String> onChange) {
            this.definition = definition;
            this.field = field;
            field.setResponder(value -> {
                if (!syncing) onChange.accept(value);
            });
        }

        @Override public String value() { return field.getValue(); }
        @Override public boolean valid() { return validInput(definition, value()); }
        @Override public AbstractWidget widget() { return field; }

        @Override public void setEnabled(boolean enabled) {
            field.active = enabled;
            field.setEditable(enabled);
        }

        @Override public void syncFromModel(String value) {
            if (field.getValue().equals(value)) return;
            syncing = true;
            try {
                field.setValue(value);
            } finally {
                syncing = false;
            }
        }
    }

    private static final class CyclingEditor<T> implements SettingValueEditor {
        private final GameSettingDefinition definition;
        private final Button widget;
        private final CyclingControl<T> control;
        private String value;

        CyclingEditor(GameSettingDefinition definition, String initial, List<T> choices,
                Function<String, T> parse, Function<T, String> encode, Function<T, Component> label,
                Consumer<String> onChange, UiRect bounds) {
            this.definition = definition;
            value = initial;
            control = new CyclingControl<>(choices, () -> parse.apply(value), label, selected -> {
                value = encode.apply(selected);
                onChange.accept(value);
            }, bounds);
            widget = control.widget();
            GameSettingText.tooltip(definition).ifPresent(text -> widget.setTooltip(Tooltip.create(text)));
        }

        public String value() { return value; }
        public boolean valid() { return validInput(definition, value); }
        public AbstractWidget widget() { return widget; }
        public void syncFromModel(String value) {
            if (this.value.equals(value)) return;
            this.value = value;
            control.refresh();
        }
    }

}
