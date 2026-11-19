package net.methanium.veiled.client.onboarding;

import static net.methanium.veiled.client.onboarding.OnboardingTriggers.*;
import static net.methanium.veiled.client.onboarding.OnboardingExposure.*;
import static net.methanium.veiled.client.onboarding.OnboardingMatchContext.*;
import static net.methanium.veiled.client.onboarding.OnboardingAnchors.*;
import static net.methanium.veiled.client.onboarding.OnboardingAudience.*;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.UUID;
import java.util.List;
import java.util.function.BiPredicate;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.client.VeiledKeyMappings;
import net.methanium.veiled.client.screen.letters.model.LetterKind;
import net.methanium.veiled.client.session.ClientGameState;
import net.methanium.veiled.client.session.ClientNightInput;
import net.methanium.veiled.client.session.ClientRoomSession;
import net.methanium.veiled.client.setup.ClientBookReferenceState;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.network.view.gameplay.PlayerGameView;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.client.gui.screens.Screen;
import net.methanium.veiled.client.screen.widgets.UiRect;

public final class ClientOnboarding {
    private static KeyMapping skip, replayKey, settings;
    private static OnboardingRuntime runtime;

    private static OnboardingRuntime runtime() {
        var token = ClientRoomSession.token();
        if (runtime == null || !runtime.token.equals(token)) {
            clear();
            runtime = new OnboardingRuntime(token);
        }
        return runtime;
    }

    private ClientOnboarding() {}

    public static void register() {
        var category = KeyMapping.Category.register(Veiled.id("onboarding"));
        skip = KeyMappingHelper.registerKeyMapping(new KeyMapping(
            "key.veiled.onboarding_skip", InputConstants.Type.KEYBOARD, InputConstants.KEY_SPACE, category));
        replayKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
            "key.veiled.onboarding_replay", InputConstants.Type.KEYBOARD, InputConstants.KEY_F9, category));
        settings = KeyMappingHelper.registerKeyMapping(new KeyMapping(
            "key.veiled.onboarding_settings", InputConstants.Type.KEYBOARD, InputConstants.KEY_F10, category));
        OnboardingTracks.register();
        ClientLifecycleEvents.CLIENT_STARTED.register(PROGRESS::load);
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> { PROGRESS.close(); OnboardingTracks.close(); });
        ClientTickEvents.END_CLIENT_TICK.register(ClientOnboarding::tick);
        HudElementRegistry.attachElementBefore(VanillaHudElements.CHAT, Veiled.id("onboarding"), (graphics, delta) -> {
            if (Minecraft.getInstance().gui.screen() == null) render(graphics);
        });
        ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> {
            OnboardingExposure.screenInitialized(screen);
            if (anchorScreen == screen) { anchorScreen = null; roleLinkBounds = List.of(); roleLinkHit = null; }
            ScreenEvents.remove(screen).register(current -> {
                if (anchorScreen == current) { anchorScreen = null; roleLinkBounds = List.of(); roleLinkHit = null; }
                if (seatScreen == current) { seatScreen = null; seatBounds = null; }
                if (selfSeatScreen == current) { selfSeatScreen = null; selfSeatBounds = null; }
                if (bookScreen == current) { bookScreen = null; bookBounds = null; }
                if (targetScreen == current) { targetScreen = null; targetBounds = null; }
                if (actionScreen == current) { actionScreen = null; actionBounds = null; }
                if (navigationScreen == current) { navigationScreen = null; navigationTarget = null; navigationBounds = null; }
                if (skipScreen == current) { skipScreen = null; skipBounds = null; }
            });
            ScreenEvents.afterExtract(screen).register((current, graphics, x, y, delta) -> {
                if (client.gui.screen() == current) render(graphics);
            });
        });
        OnboardingInputGate.register(skip, replayKey, new OnboardingInputGate.Hooks(
            () -> runtime().active, () -> runtime().waitingForNavigation, () -> runtime().waitingForRoleLink, ClientOnboarding::dismiss, ClientOnboarding::replay));
    }

    public static void roleLinkAnchor(Screen screen, List<UiRect> bounds, BiPredicate<Double, Double> hit) {
        if (screen != Minecraft.getInstance().gui.screen()) return;
        anchorScreen = screen;
        roleLinkBounds = bounds.size() <= 16 ? List.copyOf(bounds) : List.of();
        roleLinkHit = hit;
        anchorTick = tickCount;
    }

    public static void inventoryAnchors(Screen screen, UiRect seating, UiRect actions, UiRect book, UiRect target) {
        if (screen != Minecraft.getInstance().gui.screen()) return;
        if (match != null && !ended) inventoryExposureTick = tickCount;
        seatScreen = screen; seatBounds = seating; seatTick = tickCount;
        actionScreen = screen; actionBounds = actions; actionAnchorTick = tickCount;
        if (book != null) { bookScreen = screen; bookBounds = book; bookTick = tickCount; bookControlExposureTick = tickCount; }
        if (target != null) { targetScreen = screen; targetBounds = target; targetTick = tickCount; }
    }

    public static void navigationAnchor(Screen screen, net.minecraft.client.gui.components.AbstractWidget target) {
        if (screen != Minecraft.getInstance().gui.screen()) return;
        navigationScreen = screen;
        navigationTarget = target != null && target.visible && target.active ? target : null;
        navigationBounds = navigationTarget == null ? null : new UiRect(target.getX(), target.getY(), target.getRight(), target.getBottom());
        navigationTick = tickCount;
    }

    public static void selfSeatAnchor(Screen screen, UiRect bounds) {
        if (screen != Minecraft.getInstance().gui.screen()) return;
        selfSeatScreen = screen; selfSeatBounds = bounds; selfSeatTick = tickCount;
    }

    public static void recapVisible(Screen screen) {
        if (screen != Minecraft.getInstance().gui.screen()) return;
        recapScreen = screen;
        recapConnection = ClientRoomSession.token();
        recapExposureTick = tickCount;
    }

    public static void screenChanged(Screen installed) {
        var next = net.methanium.veiled.client.screen.book.BookWorkspaceToken.of(installed);
        if (currentWorkspace != null && currentWorkspace != next && match != null && !ended && roleVisible)
            workspaceExitPending = true;
        currentWorkspace = next;
    }

    public static void observerPortalEncountered() {
        if (observerSession != null && observerSession.equals(net.methanium.veiled.client.session.ClientAudienceState.observerSessionId())
                && ClientRoomSession.token().equals(observerConnection)) observerPortalTick = tickCount;
    }

    public static void actionControlsVisible(net.methanium.veiled.client.screen.diagram.DiagramInteractionController interaction,
            java.util.Set<String> topics, boolean ability, boolean prompt, java.util.Set<UUID> limitedHandles) {
        if (match == null || ended) return;
        actionExposureTick = tickCount;
        visibleActionTopics = java.util.Set.copyOf(topics);
        visibleAbilityControl = ability; visiblePromptControl = prompt;
        visibleLimitedHandles = java.util.Set.copyOf(limitedHandles);
        visibleTargetTopic = null;
        visibleTargetHandle = interaction.activeAbilityId();
        if (interaction.activeAbilityId() == null || interaction.pendingSubmission() || interaction.selectedCount() != 0
                || interaction.targetSpec() == null) return;
        visibleTargetTopic = switch (interaction.targetSpec().kind()) {
            case PLAYER -> "target.player";
            case PLAYER_LIST -> interaction.automaticallySubmitsCompleteList() ? "target.list_auto" : "target.list";
            case PLAYER_ROLE_GUESS -> "target.player_role";
            case GUESS_LIST -> interaction.automaticallySubmitsCompleteList() ? "target.guesses_auto" : "target.guesses";
            case ROLE -> "target.role";
            case PLAYER_DIRECTION -> "target.direction";
            default -> null;
        };
    }

    public static void selectorChanged(UUID handle, boolean guesses, boolean automatic) {
        var view = ClientGameState.view();
        if (!PROGRESS.loaded() || handle == null || ended || view == null || !view.matchId().equals(match)
                || !ClientRoomSession.token().equals(connection)
                || view.abilities().stream().noneMatch(ability -> handle.equals(ability.instanceId()))) return;
        PROGRESS.practise(guesses ? automatic ? "target.guesses_auto" : "target.guesses"
            : automatic ? "target.list_auto" : "target.list");
    }

    public static boolean suppressGameplayShortcut(Screen screen, net.minecraft.client.input.KeyEvent event) {
        return OnboardingInputGate.guided(screen) && !net.methanium.veiled.client.BookGameplayInput.permits(screen, event);
    }
    public static boolean suppressGameplayShortcut(Screen screen, net.minecraft.client.input.MouseButtonEvent event) {
        return OnboardingInputGate.guided(screen) && !net.methanium.veiled.client.BookGameplayInput.permits(screen, event);
    }

    public static void participantViewAccepted(PlayerGameView previous, PlayerGameView view) {
        var token = ClientRoomSession.token();
        var room = net.methanium.veiled.client.setup.ClientRoomState.view();
        UUID epoch = room == null ? null : room.roomEpoch();
        boolean sameScope = token.equals(connection) && view.matchId().equals(match) && view.selfId().equals(viewer)
            && java.util.Objects.equals(epoch, roomEpoch);
        if (!sameScope) {
            clear();
            connection = token;
            match = view.matchId();
            viewer = view.selfId();
            roomEpoch = epoch;
            screenChanged(Minecraft.getInstance().gui.screen());
        }
        String identity = view.ownRole() == null ? null : view.ownRole().id() + ":" + view.ownRole().team();
        if (!java.util.Objects.equals(role, identity)) {
            if (sameScope && role != null && identity != null) identityChanged = true;
            role = identity;
            roleVisible = false;
            roleReadVisible = false;
            roleLinkFollowed = false;
        }
        if (view.result() != null || view.phase() == MatchPhase.GAME_END) {
            ended = true;
            cancelActive();
            return;
        }
        if (sameScope && previous != null && !previous.alive() && view.alive()) revived = true;
        if (!view.alive()) revived = false;
        if (sameScope && previous != null && previous.matchId().equals(view.matchId()) && previous.selfId().equals(view.selfId())
                && previous.round() == view.round() && isNight(previous) && isNight(view)
                && ClientNightInput.from(previous).pending() && !ClientNightInput.from(view).pending()) nightCompleted = true;
        if (!isNight(view) || ClientNightInput.from(view).pending()) nightCompleted = false;
    }

    public static void letterVisible(LetterKind kind) {
        if (match == null || ended) return;
        exposedLetter = kind;
        letterExposureTick = tickCount;
        switch (kind) {
            case ROLE -> { roleVisible = true; roleReadVisible = true; }
            case TEAM_DOSSIER -> teamLetterVisible = true;
            case SAFE_CLAIMS -> safeClaimsVisible = true;
            default -> { }
        }
    }

    public static void roleDetailVisible(String roleId) {
        var view = ClientGameState.view();
        if (!ended && view != null && view.matchId().equals(match) && ClientRoomSession.token().equals(connection)
                && view.ownRole() != null && view.ownRole().id().equals(roleId))
        {
            roleDetailExposureTick = tickCount;
            roleDetailScreen = Minecraft.getInstance().gui.screen();
            if (roleLinkFollowed) {
                PROGRESS.practise("role.read");
                roleLinkFollowed = false;
            }
            if (runtime().waitingForRoleLink && "role.read".equals(runtime().active)) {
                PROGRESS.practise("role.read");
                cancelActive();
            }
        }
    }

    public static void roleLinkSelected(String roleId) {
        var view = ClientGameState.view();
        if (view == null || !view.matchId().equals(match) || view.ownRole() == null
                || !view.ownRole().id().equals(roleId) || !ClientRoomSession.token().equals(connection)) return;
        roleLinkFollowed = true;
        if ("role.read".equals(runtime().active)) {
            cancelActive();
        }
    }

    public static void matchEnded(UUID matchId) {
        if (matchId != null && matchId.equals(match)) { ended = true; cancelActive(); }
        if (matchId != null && matchId.equals(observerMatch)) { observerEnded = true; cancelActive(); }
    }

    public static void clear() {
        if (runtime != null) runtime.close();
        runtime = null;
        OnboardingMatchContext.clear();
        OnboardingExposure.clear();
        OnboardingAnchors.clear();
        clearObserver();
        recapScreen = null; recapConnection = null; recapExposureTick = 0;
    }

    private static void tick(Minecraft client) {
        tickCount++;
        if (tickCount % 400 == 0) PROGRESS.retry();
        while (settings.consumeClick()) if (client.gui.screen() == null && PROGRESS.loaded())
            client.gui.setScreen(new OnboardingSettingsScreen(null));
        while (skip.consumeClick()) if (client.gui.screen() == null && runtime().active != null) dismiss();
        while (replayKey.consumeClick()) if (client.gui.screen() == null) replay();
        if (runtime().replayRequested && !(client.gui.screen() instanceof OnboardingSettingsScreen)) {
            runtime().replayRequested = false;
            replay();
        }
        if (client.gui.screen() instanceof OnboardingSettingsScreen) {
            cancelActive(); runtime().rendered = false; return;
        }
        if (client.gui.screen() == recapScreen && recapScreen != null && tickCount - recapExposureTick <= 2
                && ClientRoomSession.token().equals(recapConnection) && recapScreen instanceof net.methanium.veiled.client.screen.recap.MatchRecapScreen recap
                && recap.ownsConnection() && !resultInProgress()) {
            tickRecap(client);
            return;
        }
        if (net.methanium.veiled.client.session.ClientAudienceState.observing()) {
            tickObserver(client);
            return;
        }
        if (observerSession != null) {
            clearObserver();
            cancelActive(); runtime().rendered = false;
        }
        PlayerGameView view = ClientGameState.view();
        var room = net.methanium.veiled.client.setup.ClientRoomState.view();
        if (!PROGRESS.loaded() || !PROGRESS.preference("enabled") || !PROGRESS.preference("subtitlesEnabled") || view == null || ended || match == null || !match.equals(view.matchId())
                || !connection.equals(ClientRoomSession.token())
                || net.methanium.veiled.client.session.ClientAudienceState.observing()
                || !java.util.Objects.equals(roomEpoch, room == null ? null : room.roomEpoch())
                || room != null && (room.surface() != net.methanium.veiled.network.view.gameplay.publicview.PlayerSurface.ACTIVE_PARTICIPANT
                    || !match.equals(room.matchId()))) { cancelActive(); runtime().rendered = false; return; }
        if (net.methanium.veiled.client.hud.ClientUiState.lastError() != null) {
            cancelActive(); runtime().rendered = false; return;
        }
        if ((ClientNightInput.from(view).hasRequiredChoice() || view.prompts().stream().anyMatch(prompt -> prompt.canAnswer()))
                && runtime().active != null && !runtime().active.equals("prompt.new") && !runtime().active.equals("ability.find")
                && !runtime().active.equals("ability.agreement") && !runtime().active.startsWith("target.")) {
            cancelActive(); runtime().rendered = false;
        }
        if (currentWorkspace != null && bookWorkspaceTick > 0 && tickCount - bookWorkspaceTick <= 2) {
            if (!PROGRESS.practised("book.open")) PROGRESS.practise("book.open");
            if ("book.open".equals(runtime().active)) cancelActive();
        }
        if (inventoryExposed()) {
            if (!PROGRESS.practised("inventory.open")) PROGRESS.practise("inventory.open");
            workspaceExitPending = false;
            if ("inventory.open".equals(runtime().active) || "night.open_inventory".equals(runtime().active)) cancelActive();
        }
        if ("ability.find".equals(runtime().active) && runtime().scheduler.waitsForInteraction(runtime().activeToken)
                && net.methanium.veiled.client.screen.inventory.VeiledScreen.isActionSelector(client.gui.screen())
                && actionSurfaceExposed()) {
            PROGRESS.practise("ability.find");
            cancelActive();
        }
        retiredTargets.removeIf(occurrence -> occurrence.round() != view.round());
        if (runtime().active != null && !relevant(runtime().active, view)) {
            if (activeTarget != null && retiredTargets.size() < 128 && view.abilities().stream().noneMatch(ability -> ability.instanceId().equals(activeTarget.handle())
                    && ability.availableNow() && ability.selectedTarget() == null && !ability.selectionLocked()))
                retiredTargets.add(activeTarget);
            cancelActive();
        }
        runtime().scheduler.reconcile(view, candidates(view, client));
        String urgent = urgentCandidate(view);
        if (urgent != null && !urgent.equals(runtime().active)) {
            cancelActive(); runtime().active = urgent; runtime().activeToken = runtime().scheduler.start(view, urgent, OnboardingScheduler.Mode.AUTO); runtime().rendered = false;
        }
        if (runtime().waitingForNavigation && "role.read".equals(runtime().active))
            runtime().waitingForRoleLink = PROGRESS.preference("guidedNavigationEnabled") && anchorScreen == client.gui.screen()
                && tickCount - anchorTick <= 2 && !roleLinkBounds.isEmpty();
        if (runtime().active != null && !runtime().waitingForNavigation && runtime().rendered && client.getWindow().isFocused() && !client.getWindow().isIconified()) {
            if (++runtime().visibleTicks >= 240) {
                if (runtime().scheduler.finish(runtime().activeToken, false)) PROGRESS.complete(runtime().active, false);
                if (runtime().scheduler.waitsForInteraction(runtime().activeToken)) {
                    runtime().waitingForNavigation = true;
                    runtime().scheduler.waitForInteraction(runtime().activeToken);
                } else cancelActive();
                runtime().visibleTicks = 0;
            }
        }
        runtime().rendered = false;
        if (runtime().active != null || client.gui.overlay() != null) return;
        String next = runtime().scheduler.next(view, client);
        if (next != null) {
            runtime().active = next; runtime().visibleTicks = 0;
            runtime().activeToken = runtime().scheduler.start(view, next, OnboardingScheduler.Mode.AUTO);
            activeTarget = next.startsWith("target.") && visibleTargetHandle != null
                ? new TargetOccurrence(visibleTargetHandle, view.round(), next) : null;
            activeDocument = next.equals("document.read") ? physicalDocument : null;
        }
    }

    private static boolean resultInProgress() {
        var participant = ClientGameState.view();
        var observer = net.methanium.veiled.client.session.ClientAudienceState.view();
        return participant != null && participant.phase() == MatchPhase.GAME_END
            || observer != null && observer.match().phase() == MatchPhase.GAME_END;
    }

    private static void tickRecap(Minecraft client) {
        if (!PROGRESS.loaded() || !PROGRESS.preference("enabled") || !PROGRESS.preference("subtitlesEnabled")) {
            cancelActive(); runtime().rendered = false; return;
        }
        if (runtime().active != null && !runtime().active.equals("match.recap")) cancelActive();
        advancePassivePresentation(client);
        if (runtime().active == null && client.gui.overlay() == null && !PROGRESS.covered("match.recap")) runtime().active = "match.recap";
    }

    private static void tickObserver(Minecraft client) {
        var audience = net.methanium.veiled.client.session.ClientAudienceState.view();
        var session = net.methanium.veiled.client.session.ClientAudienceState.observerSessionId();
        var observedMatch = net.methanium.veiled.client.session.ClientAudienceState.matchId();
        var owner = ClientRoomSession.token();
        if (!java.util.Objects.equals(observerSession, session) || !java.util.Objects.equals(observerMatch, observedMatch)
                || !java.util.Objects.equals(observerConnection, owner)) {
            observerSession = session; observerMatch = observedMatch; observerConnection = owner;
            observerEnded = false;
            observerPortalTick = 0;
            cancelActive(); runtime().rendered = false;
        }
        if (!PROGRESS.loaded() || !PROGRESS.preference("enabled") || !PROGRESS.preference("subtitlesEnabled")
                || observerEnded || session == null || observedMatch == null || audience == null
                || !net.methanium.veiled.client.session.ClientAudienceState.isLocalOrdinaryObserver()
                || !net.methanium.veiled.client.session.ClientAudienceState.inObservedMatch()
                || client.gui.screen() != null && !(client.gui.screen() instanceof net.methanium.veiled.client.screen.ObserverScreen)
                || audience.match().phase() == MatchPhase.GAME_END) {
            cancelActive(); runtime().rendered = false; return;
        }
        if (runtime().active != null && !runtime().active.equals("observer.enter") && !runtime().active.equals("observer.portal")) cancelActive();
        advancePassivePresentation(client);
        if (runtime().active == null && client.gui.overlay() == null) {
            if (observerPortalTick > 0 && tickCount - observerPortalTick <= 60 && !PROGRESS.covered("observer.portal")) runtime().active = "observer.portal";
            else if (!PROGRESS.covered("observer.enter")) runtime().active = "observer.enter";
        }
    }

    static boolean preference(String name) { return PROGRESS.preference(name); }

    static void preference(String name, boolean value) {
        PROGRESS.preference(name, value);
        if (name.equals("guidedNavigationEnabled") && !value) runtime().waitingForRoleLink = false;
        if (!PROGRESS.preference("enabled") || !PROGRESS.preference("subtitlesEnabled")) {
            cancelActive();
        }
    }

    static void resetProgress() {
        cancelActive();
        runtime().rendered = false;
        PROGRESS.reset(Minecraft.getInstance());
    }

    static void requestReplay() { runtime().replayRequested = true; }

    static boolean replay() {
        var view = ClientGameState.view();
        if ("match.recap".equals(runtime().lastPresented) && PROGRESS.loaded() && PROGRESS.preference("enabled")
                && PROGRESS.preference("subtitlesEnabled") && runtime().active == null && recapScreen != null
                && recapScreen == Minecraft.getInstance().gui.screen() && ClientRoomSession.token().equals(recapConnection)
                && tickCount - recapExposureTick <= 2
                && recapScreen instanceof net.methanium.veiled.client.screen.recap.MatchRecapScreen recap
                && recap.ownsConnection() && !resultInProgress()) {
            runtime().active = runtime().lastPresented; runtime().visibleTicks = 0; return true;
        }
        if (("observer.enter".equals(runtime().lastPresented) || "observer.portal".equals(runtime().lastPresented)
                && observerPortalTick > 0 && tickCount - observerPortalTick <= 60)
                && PROGRESS.loaded() && PROGRESS.preference("enabled")
                && PROGRESS.preference("subtitlesEnabled") && runtime().active == null && observerSession != null
                && observerSession.equals(net.methanium.veiled.client.session.ClientAudienceState.observerSessionId())
                && java.util.Objects.equals(observerMatch, net.methanium.veiled.client.session.ClientAudienceState.matchId())
                && ClientRoomSession.token().equals(observerConnection) && !observerEnded
                && net.methanium.veiled.client.session.ClientAudienceState.isLocalOrdinaryObserver()
                && net.methanium.veiled.client.session.ClientAudienceState.inObservedMatch()) {
            runtime().active = runtime().lastPresented; runtime().visibleTicks = 0; return true;
        }
        if (!PROGRESS.loaded() || !PROGRESS.preference("enabled") || !PROGRESS.preference("subtitlesEnabled")
                || runtime().active != null || ended || runtime().lastPresented == null || view == null || !view.matchId().equals(match)
                || !ClientRoomSession.token().equals(connection)
                || net.methanium.veiled.client.session.ClientAudienceState.observing()
                || !java.util.Objects.equals(roomEpoch, net.methanium.veiled.client.setup.ClientRoomState.view() == null ? null
                    : net.methanium.veiled.client.setup.ClientRoomState.view().roomEpoch())
                || !relevant(runtime().lastPresented, view)) return false;
        runtime().active = runtime().lastPresented;
        runtime().activeToken = runtime().scheduler.start(view, runtime().lastPresented, OnboardingScheduler.Mode.REPLAY);
        activeTarget = null;
        activeDocument = null;
        runtime().visibleTicks = 0;
        return true;
    }

    private static void dismiss() {
        boolean current = runtime().activeToken == 0 ? passivePresentationCurrent() : runtime().scheduler.finish(runtime().activeToken, true);
        if (current) PROGRESS.complete(runtime().active, true);
        cancelActive();
    }

    private static boolean passivePresentationCurrent() {
        if ("match.recap".equals(runtime().active))
            return recapScreen == Minecraft.getInstance().gui.screen() && recapScreen instanceof net.methanium.veiled.client.screen.recap.MatchRecapScreen recap
                && recap.ownsConnection() && ClientRoomSession.token().equals(recapConnection)
                && tickCount - recapExposureTick <= 2 && !resultInProgress();
        var audience = net.methanium.veiled.client.session.ClientAudienceState.view();
        return ("observer.enter".equals(runtime().active) || "observer.portal".equals(runtime().active)) && !observerEnded
            && observerSession != null && observerSession.equals(net.methanium.veiled.client.session.ClientAudienceState.observerSessionId())
            && java.util.Objects.equals(observerMatch, net.methanium.veiled.client.session.ClientAudienceState.matchId())
            && ClientRoomSession.token().equals(observerConnection)
            && net.methanium.veiled.client.session.ClientAudienceState.isLocalOrdinaryObserver()
            && net.methanium.veiled.client.session.ClientAudienceState.inObservedMatch()
            && audience != null && audience.match().phase() != MatchPhase.GAME_END;
    }

    private static void cancelActive() {
        runtime().scheduler.cancel();
        runtime().active = null;
        activeTarget = null;
        activeDocument = null;
        runtime().waitingForRoleLink = false;
        runtime().waitingForNavigation = false;
        runtime().activeToken = 0;
        runtime().visibleTicks = 0;
    }

    private static void advancePassivePresentation(Minecraft client) {
        if (runtime().active != null && runtime().rendered && client.getWindow().isFocused() && !client.getWindow().isIconified()
                && ++runtime().visibleTicks >= 240) {
            if (passivePresentationCurrent()) PROGRESS.complete(runtime().active, false);
            cancelActive();
        }
        runtime().rendered = false;
    }

    private static void render(GuiGraphicsExtractor graphics) {
        if (runtime().active == null || graphics.guiWidth() < 100 || graphics.guiHeight() < 100) return;
        var client = Minecraft.getInstance();
        var text = OnboardingTracks.text(runtime().active, client);
        int width = Math.min(420, graphics.guiWidth() - 24);
        var lines = client.font.split(text, width - 16);
        int height = (lines.size() + 1) * client.font.lineHeight + 14;
        if (height > graphics.guiHeight() / 2) {
            if (runtime().waitingForRoleLink) cancelActive();
            return;
        }
        runtime().lastPresented = runtime().active;
        int left = (graphics.guiWidth() - width) / 2;
        int top = graphics.guiHeight() - height - 12;
        if (client.gui.screen() instanceof net.minecraft.client.gui.screens.ChatScreen) top = 12;
        if (OnboardingInputGate.guided(client.gui.screen())) {
            for (var bounds : OnboardingInputGate.bounds(client.gui.screen())) {
                if (bounds.left() < left + width && bounds.right() > left
                        && bounds.top() < top + height && bounds.bottom() > top) {
                    top = 12;
                    break;
                }
            }
        }
        graphics.nextStratum();
        if (OnboardingInputGate.guided(client.gui.screen())) OnboardingSpotlight.mask(graphics, OnboardingInputGate.bounds(client.gui.screen()));
        if ("inventory.seats".equals(runtime().active) && seatScreen == client.gui.screen()
                && seatBounds != null && seatBounds.width() > 1 && seatBounds.height() > 1 && tickCount - seatTick <= 2) {
            OnboardingSpotlight.outline(graphics, seatBounds);
            if (selfSeatScreen == client.gui.screen() && selfSeatBounds != null && tickCount - selfSeatTick <= 2)
                OnboardingSpotlight.outline(graphics, selfSeatBounds);
        }
        if (runtime().active.equals("vote.basics") || runtime().active.equals("vote.turn") || runtime().active.equals("vote.dead") || runtime().active.equals("meeting.early_end")) {
            if (selfSeatScreen == client.gui.screen() && selfSeatBounds != null && tickCount - selfSeatTick <= 2)
                OnboardingSpotlight.outline(graphics, selfSeatBounds);
            else if (client.gui.screen() == null) {
                var binding = VeiledKeyMappings.TOGGLE_HAND.getTranslatedKeyMessage();
                int cueWidth = client.font.width(binding) + 12;
                var cue = new UiRect(8, 8, 8 + cueWidth, 12 + client.font.lineHeight + 8);
                graphics.fill(cue.left(), cue.top(), cue.right(), cue.bottom(), 0xE0101010);
                graphics.text(client.font, binding, cue.left() + 6, cue.top() + 6, 0xFFFFFFFF, false);
                OnboardingSpotlight.outline(graphics, cue);
            }
        }
        if ("book.open".equals(runtime().active) && bookScreen == client.gui.screen()
                && bookBounds != null && tickCount - bookTick <= 2) OnboardingSpotlight.outline(graphics, bookBounds);
        if (runtime().active.startsWith("target.") && targetScreen == client.gui.screen()
                && targetBounds != null && targetBounds.width() > 1 && targetBounds.height() > 1 && tickCount - targetTick <= 2) {
            OnboardingSpotlight.outline(graphics, targetBounds);
        }
        if ((runtime().active.startsWith("ability.") || runtime().active.equals("prompt.new")) && actionScreen == client.gui.screen()
                && actionBounds != null && actionBounds.width() > 1 && actionBounds.height() > 1 && tickCount - actionAnchorTick <= 2) {
            OnboardingSpotlight.outline(graphics, actionBounds);
        }
        graphics.fill(left, top, left + width, top + height, 0xE0101010);
        int y = top + 6;
        for (var line : lines) { graphics.text(client.font, line, left + 8, y, 0xFFFFFFFF, false); y += client.font.lineHeight; }
        var skip = Component.translatable("onboarding.veiled.skip", ClientOnboarding.skip.getTranslatedKeyMessage());
        graphics.text(client.font, skip, left + 8, y + 2, 0xFFCCCCCC, false);
        skipScreen = client.gui.screen();
        skipBounds = new UiRect(left + 8, y + 2, Math.min(left + width - 8, left + 8 + client.font.width(skip)),
            y + 2 + client.font.lineHeight);
        skipTick = tickCount;
        captionTick = tickCount;
        runtime().rendered = true;
    }

}
