package net.methanium.veiled.client.screen.widgets;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;

public final class CyclingControl<T> {
    private final Supplier<T> selected;
    private final Function<T, Component> label;
    private final Button button;

    public CyclingControl(List<T> values, Supplier<T> selected, Function<T, Component> label,
            Consumer<T> choose, UiRect bounds) {
        var choices = List.copyOf(values);
        if (choices.isEmpty()) throw new IllegalArgumentException("Empty cycling choices");
        this.selected = selected;
        this.label = label;
        button = Button.builder(label.apply(selected.get()), pressed -> {
            T next = choices.get((choices.indexOf(selected.get()) + 1) % choices.size());
            choose.accept(next);
            refresh();
        }).bounds(bounds.left(), bounds.top(), bounds.width(), bounds.height()).build();
    }

    public Button widget() { return button; }

    public void refresh() {
        button.setMessage(label.apply(selected.get()));
    }
}
