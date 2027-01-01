package net.methanium.veiled.client.screen.setup.room;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.methanium.veiled.client.screen.widgets.UiRect;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.ImageButton;
import net.minecraft.client.gui.components.PlayerFaceExtractor;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.components.WidgetSprites;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.input.InputWithModifiers;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvents;

/** Rebuilds the visible content from current state while keeping each keyed widget, so focus and hover survive updates. */
public final class BookUi {
    public static final int INK = 0xFF3B2A1E, FADE = 0xFF8A7560, RED = 0xFFA3261C, GREEN = 0xFF3F6B2A, AMBER = 0xFF9A5B00;
    public static final int RULE = 0xFFC9B391, MARK = 0xFFE2CDA4, PAPER = 0xFFFBF1DC, WHITE = 0xFFFFFFFF;
    public static final int BUTTON_HEIGHT = 20, ARROW = 16;
    private static final WidgetSprites NEXT = new WidgetSprites(Identifier.fromNamespaceAndPath("veiled", "ui/next_page"));
    private static final WidgetSprites PREVIOUS = new WidgetSprites(Identifier.fromNamespaceAndPath("veiled", "ui/previous_page"));

    enum Layer { BEHIND, PAGE, LETTER }
    @FunctionalInterface
    public interface Paint { void draw(GuiGraphicsExtractor graphics, boolean hovered); }
    private record Item(Paint paint, AbstractWidget widget) {}

    private final Font font = Minecraft.getInstance().font;
    private final Map<Layer, List<Item>> items = new java.util.EnumMap<>(Layer.class);
    private final Map<String, AbstractWidget> retained = new HashMap<>();
    private final Map<String, Runnable> actions = new HashMap<>();
    private final Map<AbstractWidget, String> tooltips = new java.util.IdentityHashMap<>();
    private final Map<String, AbstractWidget> placed = new LinkedHashMap<>();
    private final List<AbstractWidget> interactive = new ArrayList<>();
    private Layer layer = Layer.PAGE;
    private boolean covered;
    private AbstractWidget wantedFocus;

    private final class Ink extends AbstractButton {
        private final String key;
        private Paint paint;
        private boolean turnsPage;

        Ink(String key) {
            super(0, 0, 1, 1, Component.empty());
            this.key = key;
        }
        @Override public void onPress(InputWithModifiers input) { press(key); }
        @Override protected void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
            paint.draw(graphics, active && isHoveredOrFocused());
        }
        @Override public void playDownSound(SoundManager sounds) {
            if (turnsPage) sounds.play(SimpleSoundInstance.forUI(SoundEvents.BOOK_PAGE_TURN, 1));
            else super.playDownSound(sounds);
        }
        @Override protected void updateWidgetNarration(NarrationElementOutput output) { defaultButtonNarrationText(output); }
    }

    void begin(boolean covered) {
        items.clear();
        placed.clear();
        actions.clear();
        interactive.clear();
        this.covered = covered;
        layer = Layer.PAGE;
    }
    void layer(Layer next) { layer = next; }
    List<AbstractWidget> finish() {
        retained.keySet().retainAll(placed.keySet());
        tooltips.keySet().retainAll(placed.values());
        return interactive;
    }
    AbstractWidget takeFocus() {
        var focus = wantedFocus;
        wantedFocus = null;
        return focus;
    }
    void draw(Layer drawn, GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        boolean blocked = covered && drawn != Layer.LETTER;
        for (var item : items.getOrDefault(drawn, List.of())) {
            if (item.widget() == null) item.paint().draw(graphics, false);
            else item.widget().extractRenderState(graphics, blocked ? -1 : mouseX, blocked ? -1 : mouseY, delta);
        }
    }
    private void press(String key) {
        var action = actions.get(key);
        if (action != null) action.run();
    }

    public Font font() { return font; }
    public void paint(Paint paint) { items.computeIfAbsent(layer, ignored -> new ArrayList<>()).add(new Item(paint, null)); }

    @SuppressWarnings("unchecked")
    private <W extends AbstractWidget> W place(String key, UiRect bounds, Component text, boolean active, Component tooltip,
            Runnable action, Supplier<W> create) {
        var widget = (W) retained.computeIfAbsent(key, ignored -> create.get());
        if (placed.put(key, widget) != null) throw new IllegalStateException("Duplicate book control: " + key);
        widget.setRectangle(bounds.width(), bounds.height(), bounds.left(), bounds.top());
        if (text != null) widget.setMessage(text);
        widget.active = active;
        if (action != null) actions.put(key, action);

        String shown = tooltip == null ? null : tooltip.getString();
        if (!Objects.equals(shown, tooltips.get(widget))) {
            widget.setTooltip(tooltip == null ? null : Tooltip.create(tooltip));
            tooltips.put(widget, shown);
        }
        items.computeIfAbsent(layer, ignored -> new ArrayList<>()).add(new Item(null, widget));
        if (!covered || layer == Layer.LETTER) interactive.add(widget);
        return widget;
    }

    public void hit(String key, UiRect bounds, Component label, boolean active, Component tooltip, Runnable action, Paint paint) {
        place(key, bounds, label, active, tooltip, action, () -> new Ink(key)).paint = paint;
    }
    public void turn(String key, UiRect bounds, Component label, Runnable action, Paint paint) {
        hit(key, bounds, label, true, null, action, paint);
        ((Ink) placed.get(key)).turnsPage = true;
    }
    public void button(String key, UiRect bounds, Component text, boolean active, Component tooltip, Runnable action) {
        String label = fit(text, bounds.width() - 8);
        place(key, bounds, Component.literal(label), active, tooltip == null && !label.equals(text.getString()) ? text : tooltip, action,
            () -> Button.builder(Component.empty(), ignored -> press(key)).build());
    }
    public void icon(String key, UiRect bounds, Component label, boolean active, Component tooltip, Runnable action, Paint icon) {
        hit(key, bounds, label, active, tooltip, action, (graphics, hovered) -> {
            graphics.blitSprite(net.minecraft.client.renderer.RenderPipelines.GUI_TEXTURED, Identifier.withDefaultNamespace(
                !active ? "widget/button_disabled" : hovered ? "widget/button_highlighted" : "widget/button"),
                bounds.left(), bounds.top(), bounds.width(), bounds.height());
            icon.draw(graphics, hovered);
        });
    }
    /** A new field takes the keyboard focus. */
    public EditBox field(String key, UiRect bounds, Component label, int maximum, Consumer<EditBox> created) {
        return place(key, bounds, null, true, null, null, () -> {
            var field = new EditBox(font, bounds.left(), bounds.top(), bounds.width(), bounds.height(), label);
            field.setMaxLength(maximum);
            created.accept(field);
            wantedFocus = field;
            return field;
        });
    }

    public static Component bold(Component text) { return text.copy().withStyle(ChatFormatting.BOLD); }
    public String fit(Component text, int width) {
        String full = text.getString();
        var style = text.getStyle();
        if (font.width(text) <= width) return full;
        String cut = full;
        while (!cut.isEmpty() && font.width(Component.literal(cut + "…").withStyle(style)) > width)
            cut = cut.substring(0, cut.offsetByCodePoints(cut.length(), -1));
        return cut.stripTrailing() + "…";
    }
    public void text(int x, int y, Component text, int color) { paint((graphics, hovered) -> graphics.text(font, text, x, y, color, false)); }
    public void text(int x, int y, int width, Component text, int color) {
        text(x, y, Component.literal(fit(text, width)).withStyle(text.getStyle()), color);
    }
    public void right(int right, int y, Component text, int color) { text(right - font.width(text), y, text, color); }
    public void center(UiRect area, int y, Component text, int color) {
        String line = fit(text, area.width());
        var shown = Component.literal(line).withStyle(text.getStyle());
        text(area.left() + (area.width() - font.width(shown)) / 2, y, shown, color);
    }
    /** Draws at most the given number of lines and returns the height used. */
    public int wrapped(int x, int y, int width, int maximumLines, Component text, int color) {
        var lines = font.getSplitter().splitLines(text, Math.max(1, width), net.minecraft.network.chat.Style.EMPTY);
        int count = Math.min(maximumLines, lines.size());
        for (int i = 0; i < count; i++) {
            boolean cut = i + 1 == count && lines.size() > count;
            var line = net.minecraft.locale.Language.getInstance().getVisualOrder(!cut ? lines.get(i)
                : net.minecraft.network.chat.FormattedText.composite(font.substrByWidth(lines.get(i), width - font.width("…")), net.minecraft.network.chat.FormattedText.of("…")));
            int lineY = y + i * 10;
            paint((graphics, hovered) -> graphics.text(font, line, x, lineY, color, false));
            if (cut) hint(new UiRect(x, y, x + width, lineY + 10), text);
        }
        return count * 10;
    }
    /** Uses the text's shorter version on narrow pages. */
    public Component label(String key, int width, boolean bold, Object... arguments) {
        var text = Component.translatable(key, arguments);
        var shown = bold ? bold(text) : text;
        if (font.width(shown) <= width) return shown;
        var shorter = Component.translatable(key + ".short", arguments);
        return bold ? bold(shorter) : shorter;
    }
    /** Shows a tooltip over plain text without making it a control. */
    public void hint(UiRect area, Component text) {
        paint((graphics, hovered) -> {
            var client = Minecraft.getInstance();
            int mouseX = (int) client.mouseHandler.getScaledXPos(client.getWindow());
            int mouseY = (int) client.mouseHandler.getScaledYPos(client.getWindow());
            if (!covered && area.contains(mouseX, mouseY))
                graphics.setTooltipForNextFrame(font, font.split(text, 200), mouseX, mouseY);
        });
    }
    public void rule(UiRect page, int y) { fill(page.left(), y, page.right(), y + 1, RULE); }
    public void fill(int left, int top, int right, int bottom, int color) { paint((graphics, hovered) -> graphics.fill(left, top, right, bottom, color)); }

    /** Returns the left edge, for placing more links on the same line. */
    public int linkRight(String key, int right, int y, Component text, int color, Runnable action) {
        int left = right - font.width(text);
        link(key, left, y, text, color, action);
        return left;
    }
    public void link(String key, int x, int y, Component text, int color, Runnable action) {
        int width = font.width(text);
        hit(key, new UiRect(x, y - 1, x + width, y + 11), text, true, null, action, (graphics, hovered) -> {
            graphics.text(font, text, x, y, hovered ? INK : color, false);
            graphics.fill(x, y + 9, x + width - 1, y + 10, hovered ? INK : color);
        });
    }
    public void tick(String key, UiRect row, Component text, boolean on, boolean active, Component tooltip, Runnable action) {
        String label = fit(text, row.width() - 13);
        boolean cut = !label.equals(text.getString());
        var help = !cut ? tooltip : tooltip == null ? text : text.copy().append("\n").append(tooltip);
        var state = net.minecraft.network.chat.CommonComponents.optionStatus(text, on);
        hit(key, row, state, active, help, action, (graphics, hovered) -> {
            box(graphics, row.left() + 2, row.top() + 1, on, active);
            graphics.text(font, label, row.left() + 13, row.top() + 1, !active ? FADE : hovered ? RED : INK, false);
        });
    }
    static void box(GuiGraphicsExtractor graphics, int x, int y, boolean on, boolean active) {
        graphics.fill(x, y, x + 7, y + 7, active ? INK : FADE);
        graphics.fill(x + 1, y + 1, x + 6, y + 6, PAPER);
        if (on) graphics.fill(x + 2, y + 2, x + 5, y + 5, active ? RED : FADE);
    }
    public void arrows(String key, UiRect page, int current, int count, java.util.function.IntConsumer choose) {
        arrows(key, page, Component.translatable("lobby.veiled.book.page", current + 1, Math.max(1, count)),
            current > 0 ? () -> choose.accept(current - 1) : null, current + 1 < count ? () -> choose.accept(current + 1) : null);
    }
    /** The label stays while an arrow is hidden, so the bottom line never moves. */
    public void arrows(String key, UiRect page, Component label, Runnable previous, Runnable next) {
        int y = page.bottom() - ARROW;
        if (previous == null && next == null) return;
        if (previous != null) arrow(key + "/previous", page.left(), y, PREVIOUS, "gui.veiled.previous", previous);
        if (next != null) arrow(key + "/next", page.right() - ARROW, y, NEXT, "gui.veiled.next", next);
        center(page, y + 4, label, FADE);
    }
    private void arrow(String key, int x, int y, WidgetSprites sprites, String label, Runnable action) {
        place(key, new UiRect(x, y, x + ARROW, y + ARROW), Component.translatable(label), true, null, action,
            () -> new ImageButton(ARROW, ARROW, sprites, ignored -> press(key), Component.empty()) {
                @Override public void playDownSound(SoundManager sounds) {
                    sounds.play(SimpleSoundInstance.forUI(SoundEvents.BOOK_PAGE_TURN, 1));
                }
            });
    }
    boolean pressArrow(String key, boolean next) {
        String target = key + (next ? "/next" : "/previous");
        if (!placed.containsKey(target)) return false;
        press(target);
        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.BOOK_PAGE_TURN, 1));
        return true;
    }
    public void progress(UiRect page, int y, double fraction) {
        fill(page.left(), y, page.right(), y + 5, INK);
        int width = (int) Math.round((page.width() - 2) * Math.clamp(fraction, 0, 1));
        if (width > 0) fill(page.left() + 1, y + 1, page.left() + 1 + width, y + 4, 0xFF5FA04A);
    }
    public void face(UUID player, int x, int y, int size, boolean faded) {
        paint((graphics, hovered) -> {
            var connection = Minecraft.getInstance().getConnection();
            var info = connection == null ? null : connection.getPlayerInfo(player);
            PlayerFaceExtractor.extractRenderState(graphics, info == null ? DefaultPlayerSkin.get(player) : info.getSkin(),
                x, y, size, faded ? 0x70FFFFFF : WHITE);
        });
    }
}
