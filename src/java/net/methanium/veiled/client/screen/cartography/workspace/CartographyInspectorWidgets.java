package net.methanium.veiled.client.screen.cartography.workspace;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.client.screen.widgets.UiRect;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;

final class CartographyInspectorWidgets {
    private final CartographyInspectorFormHost formHost;
    private final Consumer<AbstractWidget> register;
    private final List<Caption> captions = new ArrayList<>();
    private final List<EditBox> fields = new ArrayList<>();
    private final List<FieldValidation> validations = new ArrayList<>();
    private record FieldValidation(EditBox box, Predicate<String> valid, String message, int y) {}
    private record Caption(String text, int x, int y, int color) {}
    private record FieldIdentity(Object owner, String key) {}
    private final Map<EditBox, FieldIdentity> identities = new java.util.IdentityHashMap<>();
    private FieldIdentity focused;
    private UiRect bounds;
    private Font font;
    private int row, scroll, contentHeight;

    CartographyInspectorWidgets(CartographyInspectorFormHost formHost, Consumer<AbstractWidget> register) {
        this.formHost = formHost;
        this.register = register;
    }
    void rememberFocus(Object focus) { focused = identities.get(focus); }
    void clear() { captions.clear(); fields.clear(); validations.clear(); identities.clear(); }
    EditBox focusedField() {
        if (focused == null) return null;
        return fields.stream().filter(box -> sameField(focused, identities.get(box))).findFirst().orElse(null);
    }
    private boolean sameField(FieldIdentity first, FieldIdentity second) {
        return second != null && first.owner() == second.owner() && first.key().equals(second.key());
    }
    void begin(UiRect bounds, Font font) { this.bounds = bounds; this.font = font; row = bounds.top() + 20 - scroll; }
    void finish() { contentHeight = row + scroll - bounds.top(); }
    void resetScroll() { scroll = 0; }
    void scroll(double amount) { scroll = Math.clamp(scroll - (int) (amount * 24), 0, Math.max(0, contentHeight - bounds.height() + 12)); }
    boolean contains(EditBox box) { return fields.contains(box); }
    void addRow(AbstractWidget widget) {
        widget.visible = row >= bounds.top() + 18 && row + 20 <= bounds.bottom() - 4;
        register.accept(widget);
        row += 24;
    }
    int row() { return row; }
    void caption(String text) {
        var bounds = this.bounds; captions.add(new Caption(text, bounds.left() + 6, row, 0xFFDCCDA7)); row += 16;
    }
    void action(String key, Runnable action) {
        var bounds = this.bounds;
        var button = Button.builder(Component.translatable(key), ignored -> action.run()).bounds(bounds.left() + 6, row, Math.max(16, bounds.width() - 12), 20).build();
        button.setTooltip(Tooltip.create(Component.translatable(key)));
        register.accept(button);
        button.visible = row >= bounds.top() + 18 && row + 20 <= bounds.bottom() - 4; row += 24;
    }
    EditBox localField(String key, String initial, int limit, Predicate<String> valid) {
        var bounds = this.bounds;
        var box = fieldAt(null, key, initial, limit, valid, bounds.left() + 6, bounds.width() - 12, row);
        row += 50;
        return box;
    }
    void addInspectorField(CartographyEditorForms.FormDraft draft, String key, String initial, int limit,
            Predicate<String> valid) {
        var bounds = this.bounds;
        fieldAt(draft, key, initial, limit, valid, bounds.left() + 6, bounds.width() - 12, row);
        row += 50;
    }
    private EditBox fieldAt(CartographyEditorForms.FormDraft draft, String key, String initial, int limit,
            Predicate<String> valid, int x, int width, int y) {
        var bounds = this.bounds;
        captions.add(new Caption(Component.translatable(key).getString(), x, y, 0xFFDCCDA7));
        if (draft != null) draft.registerField(key, initial);
        var box = new EditBox(font, x, y + 16, width, 18, Component.translatable(key));
        box.setMaxLength(limit);
        var values = formHost.values();
        if (draft == null) {
            values.putIfAbsent(key, initial);
            box.setValue(values.get(key));
        } else {
            box.setValue(draft.value(key));
            box.setEditable(!draft.pending());
        }
        box.setResponder(value -> {
            if (draft == null) values.put(key, value);
            else draft.setValue(key, value);
            box.setTextColor(valid.test(value) ? 0xFFE0E0E0 : 0xFFFF8888);
        });
        box.setTextColor(valid.test(box.getValue()) ? 0xFFE0E0E0 : 0xFFFF8888);
        box.visible = y + 16 >= bounds.top() + 18 && y + 34 <= bounds.bottom() - 4;
        fields.add(box);
        identities.put(box, new FieldIdentity(draft == null ? values : draft, key));
        register.accept(box);
        String message = key.endsWith("color") ? "color_required"
            : key.contains("scale_") || key.contains("shear_") || key.contains("origin_") || key.contains("offset_") ? "number_required"
            : key.endsWith("page_width") || key.endsWith("page_height") ? "dimension_required"
            : key.contains("min_") || key.contains("max_") ? "bounds_required"
            : key.endsWith("priority") ? "integer_required" : "required";
        validations.add(new FieldValidation(box, valid, "screen.veiled.cartography." + message, y + 38));
        box.setTooltip(Tooltip.create(Component.translatable("screen.veiled.cartography." + message)));
        return box;
    }
    void actionLiteral(String text, Runnable action) {
        var bounds = this.bounds;
        var button = Button.builder(Component.literal(font.plainSubstrByWidth(text, bounds.width() - 24)), ignored -> action.run())
            .bounds(bounds.left() + 6, row, bounds.width() - 12, 20).build();
        register.accept(button);
        button.visible = row >= bounds.top() + 18 && row + 20 <= bounds.bottom() - 4; row += 24;
    }
    void conflict(CartographyEditorForms.FormKey key, Supplier<Object> current, long revision,
            Runnable beforeReload, Consumer<Object> reconciled, Runnable reopen) {
        action("screen.veiled.cartography.keep_local_form", () -> {
            Object baseline = current.get();
            formHost.forms().keepLocal(key, baseline, revision);
            reconciled.accept(baseline);
        });
        action("screen.veiled.cartography.reload_form", () -> {
            beforeReload.run();
            Object baseline = current.get();
            formHost.forms().reload(key, baseline, revision);
            reopen.run();
            reconciled.accept(baseline);
        });
    }
    void render(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        for (var caption : captions) {
                int available = bounds.width() - 12;
                graphics.text(font, font.plainSubstrByWidth(caption.text(), available), caption.x(), caption.y(), caption.color(), false);
                if (font.width(caption.text()) > available && mouseX >= caption.x() && mouseX < bounds.right() - 6
                        && mouseY >= caption.y() && mouseY < caption.y() + font.lineHeight)
                    graphics.setTooltipForNextFrame(font, Component.literal(caption.text()), mouseX, mouseY);
            }
        for (var validation : validations) if (!validation.valid().test(validation.box().getValue()))
                graphics.text(font, font.plainSubstrByWidth(Component.translatable(validation.message()).getString(), bounds.width() - 12), bounds.left() + 6, validation.y(), 0xFFFF8888, false);
    }
}
