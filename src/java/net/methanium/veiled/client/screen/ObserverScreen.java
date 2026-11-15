package net.methanium.veiled.client.screen;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.client.ClientAudienceState;
import net.methanium.veiled.game.presentation.ActionPresentationRegistry;
import net.methanium.veiled.network.view.PublicMatchView;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

/** Public-only view. No participant view or private action controls are constructed. */
public final class ObserverScreen extends Screen {
    private int offset;
    private int lineCount;
    private final PlayerDiagramRenderer diagram = new PlayerDiagramRenderer();
    private PublicMatchView textView;
    private boolean ordinary;
    private long seconds = Long.MIN_VALUE, resources = -1;
    private String language;
    private int wrapWidth = -1;
    private List<FormattedCharSequence> lines = List.of();
    private final java.util.Map<Component, List<FormattedCharSequence>> wrapped = new java.util.HashMap<>();

    public ObserverScreen() { super(Component.translatable("hud.veiled.observe.title")); }

    @Override protected void init() {
        addRenderableWidget(Button.builder(Component.translatable("hud.veiled.observe.leave"), ignored -> {
            if (minecraft.getConnection() != null) minecraft.getConnection().sendCommand("veiled observe leave");
        }).bounds(width / 2 - 150, height - 28, 146, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back"), ignored -> onClose())
            .bounds(width / 2 + 4, height - 28, 146, 20).build());
    }

    @Override public void tick() { if (!ClientAudienceState.observing()) onClose(); }

    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        graphics.fill(8, 8, width - 8, height - 36, 0xE0121820);
        var observer = ClientAudienceState.view();
        int textWidth = width >= 560 ? width / 3 : width - 40;
        int textTop = width >= 560 ? 18 : height / 2;
        if (observer != null) diagram.extractPublic(graphics, minecraft, observer.match(),
            new DiagramViewport(width >= 560 ? width / 3 + 12 : 20, 20, width - 20,
                width >= 560 ? height - 44 : height / 2 - 8), mouseX, mouseY);
        prepareText(observer == null ? null : observer.match(), textWidth - 16);
        lineCount = lines.size();
        offset = Math.min(offset, Math.max(0, lineCount * 12 - (height - 44 - textTop)));
        graphics.enableScissor(16, textTop, 20 + textWidth, height - 44);
        int first = Math.max(0, offset / 12);
        for (int index = first; index < lines.size(); index++) {
            int y = textTop - offset + index * 12;
            if (y >= height - 44) break;
            graphics.text(font, lines.get(index), 20, y, 0xFFFFFFFF, false);
        }
        graphics.disableScissor();
    }

    private void prepareText(PublicMatchView view, int width) {
        long currentSeconds = view == null || view.ticksRemaining() < 0 ? -1 : (ClientAudienceState.remainingTicks() + 19) / 20;
        long generation = net.methanium.veiled.client.recap.ClientMatchRecapStore.resourceGeneration();
        String currentLanguage = minecraft.options.languageCode;
        boolean formatChanged = wrapWidth != width || resources != generation || !java.util.Objects.equals(language, currentLanguage);
        if (!formatChanged && ordinary == ClientAudienceState.isLocalOrdinaryObserver() && seconds == currentSeconds
                && (view == null ? textView == null : view.sameContent(textView))) return;
        if (formatChanged) wrapped.clear();
        wrapWidth = width; resources = generation; language = currentLanguage;
        ordinary = ClientAudienceState.isLocalOrdinaryObserver(); seconds = currentSeconds; textView = view;
        List<Component> content = new ArrayList<>();
        content.add(Component.translatable(ClientAudienceState.isLocalOrdinaryObserver()
            ? "hud.veiled.observe.title" : "hud.veiled.observe.admin"));
        if (ClientAudienceState.isLocalOrdinaryObserver()) {
            content.add(Component.translatable("hud.veiled.observe.sneak"));
            content.add(Component.translatable("hud.veiled.observe.voice_disabled"));
        }
        if (view != null) {
            if (view.paused()) content.add(Component.translatable("hud.veiled.match_paused"));
            content.add(Component.translatable("hud.veiled.observe.phase", Component.translatable(
                "hud.veiled.phase." + phaseKey(view)), view.round()));
            if (view.ticksRemaining() >= 0) content.add(Component.translatable("hud.veiled.observe.timer",
                (ClientAudienceState.remainingTicks() + 19) / 20));
            if (view.meeting().currentNominee() != null) content.add(Component.translatable("hud.veiled.observe.nominee",
                name(view, view.meeting().currentNominee())));
            if (!view.meeting().boardOccupants().isEmpty()) content.add(Component.translatable("hud.veiled.observe.board",
                String.join(", ", view.meeting().boardOccupants().stream().map(id -> name(view, id)).toList())));
            content.add(Component.empty());
            for (var action : view.publicActions()) {
                String key = ActionPresentationRegistry.byId(action.presentationId()).publicSentenceKey();
                if (!key.isBlank()) for (UUID id : action.target().players()) content.add(Component.translatable(key, name(view, id)));
            }
            if (view.result() != null) content.add(Component.translatable(view.result().descriptionTranslationKey()));
        }
        wrapped.keySet().retainAll(content);
        lines = content.stream().flatMap(text -> wrapped.computeIfAbsent(text, key -> font.split(key, Math.max(1, width))).stream()).toList();
    }

    public static String phaseKey(PublicMatchView view) {
        return net.methanium.veiled.client.MatchPhaseText.key(view.phase(), view.meeting().state());
    }

    private static String name(PublicMatchView view, UUID id) {
        return view.players().stream().filter(player -> player.id().equals(id)).map(player -> player.name()).findFirst().orElse(id.toString());
    }

    @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        int textTop = width >= 560 ? 18 : height / 2;
        offset = Math.max(0, Math.min(Math.max(0, lineCount * 12 - (height - 44 - textTop)), offset - (int) (vertical * 20)));
        return true;
    }
    @Override public boolean isPauseScreen() { return false; }
}
