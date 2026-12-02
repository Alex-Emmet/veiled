package net.methanium.veiled.client.onboarding;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.List;
import java.util.Locale;
import net.methanium.veiled.client.session.ClientRoomSession;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

final class OnboardingHelpScreen extends Screen {
    private final Screen parent;
    private final ClientRoomSession.Token connection = ClientRoomSession.token();
    private EditBox search;
    private String query = "";
    private String selection;
    private List<String> matches = List.of();
    private int detailScroll;
    private long generation;
    private String language;

    OnboardingHelpScreen(Screen parent, String clip) {
        super(Component.translatable("onboarding.veiled.help"));
        this.parent = parent;
        var topic = clip == null ? null : OnboardingTracks.catalog().topicForClip(clip);
        selection = topic == null ? null : topic.id();
    }

    @Override protected void init() {
        int left = 12;
        int column = Math.max(80, Math.min(190, width / 2 - 16));
        search = addRenderableWidget(new EditBox(font, left, 34, column, 20, Component.translatable("gui.search")));
        search.setValue(query);
        search.setResponder(input -> { query = input; refresh(); });
        addRenderableWidget(Button.builder(Component.literal("<"), button -> select(-1)).bounds(left, 60, 30, 20).build());
        addRenderableWidget(Button.builder(Component.literal(">"), button -> select(1)).bounds(left + column - 30, 60, 30, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.back"), button -> onClose())
            .bounds(left, height - 28, 84, 20).build());
        refresh();
    }

    private void refresh() {
        generation = OnboardingTracks.generation();
        language = minecraft.getLanguageManager().getSelected();
        String filter = query.toLowerCase(Locale.ROOT).strip();
        matches = OnboardingTracks.catalog().topics().keySet().stream().sorted()
            .filter(id -> topicTitle(id).getString().toLowerCase(Locale.ROOT).contains(filter)
                || OnboardingTracks.text(id, minecraft).getString().toLowerCase(Locale.ROOT).contains(filter))
            .toList();
        if (!matches.contains(selection)) {
            selection = matches.isEmpty() ? null : matches.getFirst();
            detailScroll = 0;
        }
    }

    private void select(int offset) {
        if (matches.isEmpty()) return;
        selection = matches.get(Math.floorMod(matches.indexOf(selection) + offset, matches.size()));
        detailScroll = 0;
        minecraft.getNarrator().saySystemNow(topicTitle(selection));
    }

    private static Component topicTitle(String id) {
        var title = Component.translatable("onboarding.veiled.title." + id);
        if (!title.getString().equals("onboarding.veiled.title." + id)) return title;
        var words = id.split("\\.", 2);
        String name = words[1].replace('_', ' ').replace('.', ' ');
        return Component.literal(Character.toUpperCase(name.charAt(0)) + name.substring(1));
    }

    @Override public void onClose() {
        net.methanium.veiled.client.screen.setup.room.RoomNavigation.back(connection.equals(ClientRoomSession.token()) ? parent : null);
    }

    @Override public boolean isPauseScreen() { return false; }

    @Override public boolean keyPressed(KeyEvent event) {
        if (event.key() == InputConstants.KEY_PAGEUP || event.key() == InputConstants.KEY_PAGEDOWN) {
            detailScroll = Math.max(0, detailScroll + (event.key() == InputConstants.KEY_PAGEUP ? -1 : 1) * 40);
            return true;
        }
        return super.keyPressed(event);
    }

    @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        detailScroll = Math.max(0, detailScroll - (int) (vertical * 24));
        return true;
    }

    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        if (generation != OnboardingTracks.generation() || !minecraft.getLanguageManager().getSelected().equals(language)) refresh();
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        graphics.centeredText(font, title, width / 2, 12, 0xFFFFFFFF);
        if (selection == null) return;
        int left = 12;
        int column = Math.max(80, Math.min(190, width / 2 - 16));
        graphics.centeredText(font, Component.literal((matches.indexOf(selection) + 1) + " / " + matches.size()),
            left + column / 2, 66, 0xFFBBBBBB);
        int bodyLeft = left + column + 12;
        int bottom = height - 34;
        if (bodyLeft >= width - 12 || bottom < 56) return;
        var heading = topicTitle(selection);
        String category = selection.substring(0, selection.indexOf('.'));
        var categoryKey = "onboarding.veiled.category." + category;
        if (net.minecraft.locale.Language.getInstance().has(categoryKey)) {
            heading = Component.translatable(categoryKey).append(" · ").append(heading);
        }
        graphics.text(font, heading, bodyLeft, 36, 0xFFFFFFFF, false);
        var status = OnboardingTriggers.PROGRESS.covered(selection) ? "covered" : "unseen";
        graphics.text(font, Component.translatable("onboarding.veiled.progress." + status), bodyLeft, 48, 0xFFBBBBBB, false);
        var lines = font.split(OnboardingTracks.text(selection, minecraft), width - bodyLeft - 12);
        int top = 66;
        if (top >= bottom) return;
        detailScroll = Math.min(detailScroll, Math.max(0, lines.size() * font.lineHeight - (bottom - top)));
        graphics.enableScissor(bodyLeft, top, width - 12, bottom);
        int y = top - detailScroll;
        for (var line : lines) {
            if (y + font.lineHeight > top && y < bottom) graphics.text(font, line, bodyLeft, y, 0xFFFFFFFF, false);
            y += font.lineHeight;
        }
        graphics.disableScissor();
    }
}
