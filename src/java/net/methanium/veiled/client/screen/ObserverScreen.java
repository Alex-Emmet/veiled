package net.methanium.veiled.client.screen;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.client.session.*;
import net.methanium.veiled.client.setup.*;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.client.session.ClientAudienceState;
import net.methanium.veiled.client.observer.ClientObserverMeetingState;
import net.methanium.veiled.client.observer.ObserverDisplayPolicy;
import net.methanium.veiled.client.observer.ObserverEventPresenter;
import net.methanium.veiled.client.observer.ObserverPhaseText;
import net.methanium.veiled.client.observer.ObserverMeetingPresenter;
import net.methanium.veiled.network.view.gameplay.publicview.PublicMatchView;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

/** Read-only observer overview without participant action controls. */
public final class ObserverScreen extends Screen {
    private final UUID openedSession = ClientAudienceState.observerSessionId();
    private final UUID openedMatch = ClientAudienceState.matchId();
    private int resyncTicks;
    private int offset;
    private int lineCount;
    private int footerTop;
    private int textTop;
    private int textRight;
    private final net.methanium.veiled.client.screen.diagram.ObserverSeating diagram = new net.methanium.veiled.client.screen.diagram.ObserverSeating();
    private final ObserverEventPresenter events = new ObserverEventPresenter();
    private long meetingRevision = -1, eventRevision = -1, turnSeconds = Long.MIN_VALUE;
    private UUID association;
    private PublicMatchView textView;
    private boolean ordinary;
    private long seconds = Long.MIN_VALUE, resources = -1;
    private String language;
    private int wrapWidth = -1;
    private List<FormattedCharSequence> lines = List.of();
    private final java.util.Map<Component, List<FormattedCharSequence>> wrapped = new java.util.HashMap<>();

    public ObserverScreen() { super(Component.translatable("hud.veiled.observe.title")); }

    @Override protected void init() {
        var labels = List.of(Component.translatable("hud.veiled.observe.book"), Component.translatable("container.inventory"),
            Component.translatable("hud.veiled.observe.leave"), Component.translatable("gui.veiled.back"));
        int desired = labels.stream().mapToInt(font::width).max().orElse(0) + 20;
        int available = Math.max(1, width - 16);
        int columns = Math.max(1, Math.min(labels.size(), (available + 6) / (desired + 6)));
        int rows = (labels.size() + columns - 1) / columns;
        footerTop = Math.max(8, height - 8 - rows * 20 - (rows - 1) * 6);
        int cellWidth = Math.max(1, (available - (columns - 1) * 6) / columns);
        for (int index = 0; index < labels.size(); index++) {
            int action = index;
            int x = 8 + (index % columns) * (cellWidth + 6);
            int y = footerTop + (index / columns) * 26;
            addRenderableWidget(Button.builder(labels.get(index), ignored -> {
                if (action == 3) { onClose(); return; }
                if (!currentAssociation()) return;
                if (action == 0 && ClientAudienceState.inObservedMatch() && openedMatch != null)
                    minecraft.gui.setScreen(new net.methanium.veiled.client.observer.ObserverBookScreen(this, openedMatch));
                else if (action == 1) net.methanium.veiled.client.observer.ClientObserverInventory.request(minecraft);
                else if (action == 2 && minecraft.getConnection() != null) minecraft.getConnection().sendCommand("veiled observe leave");
            }).bounds(x, y, cellWidth, 20)
                .tooltip(net.minecraft.client.gui.components.Tooltip.create(labels.get(index))).build());
        }
    }

    private boolean currentAssociation() {
        return ClientAudienceState.observing()
            && java.util.Objects.equals(openedSession, ClientAudienceState.observerSessionId())
            && java.util.Objects.equals(openedMatch, ClientAudienceState.matchId());
    }

    @Override public void tick() {
        if (!ClientAudienceState.observing()
                || !java.util.Objects.equals(openedSession, ClientAudienceState.observerSessionId())
                || !java.util.Objects.equals(openedMatch, ClientAudienceState.matchId())) { onClose(); return; }
        var audience = ClientAudienceState.view();
        var ballot = ClientObserverMeetingState.view();
        if (resyncTicks > 0) resyncTicks--;
        if (audience != null && audience.match().phase() == net.methanium.veiled.game.session.state.MatchPhase.MEETING && audience.match().meeting().state() == net.methanium.veiled.game.mechanics.meeting.MeetingState.VOTING
                && (ballot == null || ballot.publicView().revision() != audience.match().revision()
                    || !java.util.Objects.equals(ballot.observerSessionId(), openedSession))
                && resyncTicks == 0 && net.methanium.veiled.client.setup.ClientRoomState.view() != null
                && openedSession != null && openedMatch != null) {
            net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(
                new net.methanium.veiled.network.payload.observer.RequestObserverResynchronizationPayload(
                    net.methanium.veiled.client.setup.ClientRoomState.view().roomEpoch(), openedMatch, openedSession));
            resyncTicks = 40;
        }
    }

    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        graphics.fill(8, 8, width - 8, footerTop - 4, 0xE0121820);
        var observer = ClientAudienceState.view();
        int textWidth = width >= 560 ? width / 3 : width - 40;
        textTop = width >= 560 ? 18 : (8 + footerTop) / 2;
        textRight = Math.min(width - 8, 20 + textWidth);
        if (observer != null) diagram.render(graphics, minecraft, observer.match(), width >= 560 ? width / 3 + 12 : 20, 20, width - 20,
                width >= 560 ? footerTop - 8 : textTop - 8, mouseX, mouseY);
        prepareText(observer == null ? null : observer.match(), textWidth - 16);
        lineCount = lines.size();
        offset = Math.min(offset, Math.max(0, lineCount * 12 - (footerTop - 8 - textTop)));
        graphics.enableScissor(16, textTop, textRight, footerTop - 8);
        int first = Math.max(0, offset / 12);
        for (int index = first; index < lines.size(); index++) {
            int y = textTop - offset + index * 12;
            if (y >= footerTop - 8) break;
            graphics.text(font, lines.get(index), 20, y, 0xFFFFFFFF, false);
        }
        graphics.disableScissor();
    }

    private void prepareText(PublicMatchView view, int width) {
        long currentSeconds = view == null || !ObserverDisplayPolicy.showPhaseCountdown(view) ? -1 : (ClientAudienceState.remainingTicks() + 19) / 20;
        var ballot = ClientObserverMeetingState.view();
        if (ballot != null && (view == null || ballot.publicView().revision() != view.revision()
                || !ballot.publicView().matchId().equals(view.matchId())
                || !java.util.Objects.equals(ballot.observerSessionId(), ClientAudienceState.observerSessionId()))) ballot = null;
        long currentMeetingRevision = ballot == null ? -1 : ballot.meetingRevision();
        long currentEventRevision = ballot == null ? -1 : ballot.eventRevision();
        long ticks = ballot == null ? -1 : ClientObserverMeetingState.remainingTicks();
        long currentTurnSeconds = ticks < 0 ? -1 : (ticks + 19) / 20;
        UUID currentAssociation = ClientAudienceState.observerSessionId();
        long generation = net.methanium.veiled.client.recap.ClientMatchRecapStore.resourceGeneration();
        String currentLanguage = minecraft.options.languageCode;
        boolean formatChanged = wrapWidth != width || resources != generation || !java.util.Objects.equals(language, currentLanguage);
        if (!formatChanged && ordinary == ClientAudienceState.isLocalOrdinaryObserver() && seconds == currentSeconds
                && meetingRevision == currentMeetingRevision && eventRevision == currentEventRevision && turnSeconds == currentTurnSeconds
                && java.util.Objects.equals(association, currentAssociation)
                && (view == null ? textView == null : view.sameContent(textView))) return;
        if (formatChanged) wrapped.clear();
        wrapWidth = width; resources = generation; language = currentLanguage;
        ordinary = ClientAudienceState.isLocalOrdinaryObserver(); seconds = currentSeconds; textView = view;
        meetingRevision = currentMeetingRevision; eventRevision = currentEventRevision; turnSeconds = currentTurnSeconds; association = currentAssociation;
        List<Component> content = new ArrayList<>();
        content.add(Component.translatable(ClientAudienceState.isLocalOrdinaryObserver()
            ? "hud.veiled.observe.title" : "hud.veiled.observe.admin"));
        if (ClientAudienceState.isLocalOrdinaryObserver()) {
            content.add(Component.translatable("hud.veiled.observe.sneak"));
        }
        if (view != null) {
            if (view.paused()) content.add(Component.translatable("hud.veiled.match_paused"));
            content.add(Component.translatable("hud.veiled.observe.phase", ObserverPhaseText.label(view), view.round()));
            if (currentSeconds >= 0) content.add(Component.translatable("hud.veiled.observe.timer", currentSeconds));
            if (ballot != null && ballot.meeting() != null)
                content.addAll(ObserverMeetingPresenter.lines(view, ballot.meeting(), currentTurnSeconds));
            if ((ballot == null || ballot.meeting() == null) && view.meeting().currentNominee() != null) content.add(Component.translatable("hud.veiled.observe.nominee",
                name(view, view.meeting().currentNominee())));
            if (!view.meeting().boardOccupants().isEmpty()) content.add(Component.translatable("hud.veiled.observe.board",
                String.join(", ", view.meeting().boardOccupants().stream().map(id -> name(view, id)).toList())));
            content.add(Component.empty());
            content.addAll(events.render(view, currentLanguage, generation));
            if (ballot != null) content.addAll(events.recent(view, ballot.events(), currentLanguage, generation));
            if (view.result() != null) content.add(Component.translatable(view.result().descriptionTranslationKey()));
        }
        wrapped.keySet().retainAll(content);
        lines = content.stream().flatMap(text -> wrapped.computeIfAbsent(text, key -> font.split(key, Math.max(1, width))).stream()).toList();
    }

    private static String name(PublicMatchView view, UUID id) {
        return view.players().stream().filter(player -> player.id().equals(id)).map(player -> player.name()).findFirst().orElse(id.toString());
    }

    @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        if (x < 16 || x >= textRight || y < textTop || y >= footerTop - 8)
            return super.mouseScrolled(x, y, horizontal, vertical);
        offset = Math.max(0, Math.min(Math.max(0, lineCount * 12 - (footerTop - 8 - textTop)), offset - (int) (vertical * 20)));
        return true;
    }
    @Override public boolean isPauseScreen() { return false; }
}
