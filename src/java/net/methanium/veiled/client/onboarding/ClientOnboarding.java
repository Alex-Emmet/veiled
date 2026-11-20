package net.methanium.veiled.client.onboarding;

import static net.methanium.veiled.client.onboarding.OnboardingTriggers.PROGRESS;

import net.methanium.veiled.client.onboarding.OnboardingMatchContext.TargetOccurrence;
import net.methanium.veiled.client.onboarding.OnboardingAnchors.Id;
import net.methanium.veiled.client.onboarding.model.OnboardingScope;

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
import net.minecraft.network.chat.Component;
import net.minecraft.client.gui.screens.Screen;
import net.methanium.veiled.client.screen.widgets.UiRect;

public final class ClientOnboarding {
    private static boolean stopping;
    private static java.util.concurrent.CompletableFuture<Void> shutdown;
    private static KeyMapping skip, replayKey, settings;
    private static OnboardingRuntime runtime;

    private static OnboardingRuntime runtime() {
        return runtimeFor(ClientRoomSession.token());
    }

    static OnboardingRuntime runtimeFor(ClientRoomSession.Token token) {
        java.util.Objects.requireNonNull(token, "token");
        if (runtime != null && !runtime.token.equals(token)) clear();
        if (runtime == null) runtime = new OnboardingRuntime(token);
        return runtime;
    }

    static OnboardingRuntime currentRuntime() {
        return !stopping && runtime != null && runtime.token.equals(ClientRoomSession.token()) ? runtime : null;
    }

    private ClientOnboarding() {}

    public static void register() {
        var category = KeyMapping.Category.register(Veiled.id("onboarding"));
        skip = KeyMappingHelper.registerKeyMapping(new KeyMapping(
            "key.veiled.onboarding_skip", InputConstants.Type.KEYBOARD, InputConstants.KEY_F8, category));
        replayKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
            "key.veiled.onboarding_replay", InputConstants.Type.KEYBOARD, InputConstants.KEY_F9, category));
        settings = KeyMappingHelper.registerKeyMapping(new KeyMapping(
            "key.veiled.onboarding_settings", InputConstants.Type.KEYBOARD, InputConstants.KEY_F10, category));
        OnboardingTracks.register();
        ClientLifecycleEvents.CLIENT_STARTED.register(PROGRESS::load);
        ClientTickEvents.END_CLIENT_TICK.register(ClientOnboarding::tick);
        HudElementRegistry.attachElementBefore(VanillaHudElements.CHAT, Veiled.id("onboarding"), (graphics, delta) -> {
            var client = Minecraft.getInstance();
            if (client.gui.screen() == null)
                OnboardingCaptionRenderer.render(currentRuntime(), client, graphics, skip, null, 0, 0, 0);
        });
        ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> {
            if (currentRuntime() != null) {
                runtime.exposures.screenInitialized(screen);
                runtime.anchors.invalidate();
                runtime.layoutDeferred.clear();
            }
            var controls = new OnboardingCaptionControls(screen);
            ScreenEvents.remove(screen).register(current -> {
                controls.hide();
                if (currentRuntime() != null && runtime.surface == current) runtime.anchors.invalidate();
            });
            ScreenEvents.beforeExtract(screen).register((current, graphics, x, y, delta) -> {
                controls.hide();
                if (client.gui.screen() == current && currentRuntime() != null) runtime.anchors.beginFrame();
            });
            ScreenEvents.afterExtract(screen).register((current, graphics, x, y, delta) -> {
                if (client.gui.screen() == current)
                    OnboardingCaptionRenderer.render(currentRuntime(), client, graphics, skip, controls, x, y, delta);
            });
        });
        OnboardingInputGate.register(skip, replayKey, new OnboardingInputGate.Hooks(ClientOnboarding::dismiss, ClientOnboarding::replay));
    }

    public static void roleLinkAnchor(Screen screen, List<UiRect> bounds,
            net.minecraft.client.gui.components.AbstractWidget widget, BiPredicate<Double, Double> hit) {
        if (currentRuntime() == null) return;
        if (screen != Minecraft.getInstance().gui.screen()) return;
        runtime.anchors.put(Id.ROLE_LINK, screen, bounds, widget, hit);
    }

    public static void roleLinkLayoutChanged(Screen screen) {
        if (currentRuntime() == null || screen != Minecraft.getInstance().gui.screen()) return;
        runtime.anchors.remove(Id.ROLE_LINK);
        runtime.layoutDeferred.clear();
    }

    public static void inventoryAnchors(Screen screen, UiRect seating, UiRect actions, UiRect book, UiRect target) {
        if (currentRuntime() == null) return;
        if (screen != Minecraft.getInstance().gui.screen()) return;
        if (runtime.participant.match != null && !runtime.participant.ended) runtime.exposures.inventoryExposureTick = runtime.exposures.tickCount;
        runtime.anchors.put(Id.SEATS, screen, seating);
        runtime.anchors.put(Id.ACTIONS, screen, actions);
        runtime.anchors.put(Id.BOOK, screen, book);
        runtime.anchors.put(Id.TARGET, screen, target);
        if (book != null) runtime.exposures.bookControlExposureTick = runtime.exposures.tickCount;
    }

    public static void navigationAnchor(Screen screen, net.minecraft.client.gui.components.AbstractWidget target) {
        if (currentRuntime() == null) return;
        if (screen != Minecraft.getInstance().gui.screen()) return;
        List<UiRect> bounds = target != null && target.visible && target.active
            ? List.of(new UiRect(target.getX(), target.getY(), target.getRight(), target.getBottom())) : List.of();
        runtime.anchors.put(Id.SELECTOR, screen, bounds, target, null);
    }

    public static void selfSeatAnchor(Screen screen, UiRect bounds) {
        if (currentRuntime() == null) return;
        if (screen != Minecraft.getInstance().gui.screen()) return;
        runtime.anchors.put(Id.SELF_SEAT, screen, bounds);
    }

    public static void recapVisible(Screen screen) {
        if (currentRuntime() == null) return;
        if (screen != Minecraft.getInstance().gui.screen()) return;
        runtime.audience.exposeRecap(screen, runtime.exposures.tickCount);
    }

    public static void screenChanged(Screen installed) {
        if (currentRuntime() == null) return;
        if (runtime.surface != installed) {
            runtime.surface = installed;
            runtime.scheduler.surfaceChanged();
            runtime.layoutDeferred.clear();
            if (runtime.controls != null) runtime.controls.hide();
            runtime.stopAudio();
            runtime.audioAttempted = false;
            runtime.deferredPassive.clear();
            runtime.anchors.invalidate();
            runtime.rendered = false;
        }
        if (runtime.exposures.physicalDocument != null && runtime.exposures.physicalDocument.screen() != installed) runtime.exposures.physicalDocument = null;
        var next = net.methanium.veiled.client.screen.book.BookWorkspaceToken.of(installed);
        if (runtime.exposures.currentWorkspace != null && runtime.exposures.currentWorkspace != next && runtime.participant.match != null && !runtime.participant.ended && runtime.exposures.roleVisible)
            runtime.exposures.workspaceExitPending = true;
        runtime.exposures.currentWorkspace = next;
    }

    public static void observerPortalEncountered() {
        if (currentRuntime() == null) return;
        if (runtime.audience.observerSession != null && runtime.audience.observerSession.equals(net.methanium.veiled.client.session.ClientAudienceState.observerSessionId())
                && ClientRoomSession.token().equals(runtime.audience.observerConnection)) runtime.audience.observerPortalTick = runtime.exposures.tickCount;
    }

    public static void actionControlsVisible(net.methanium.veiled.client.screen.diagram.DiagramInteractionController interaction,
            java.util.Set<String> topics, boolean ability, boolean prompt, java.util.Set<UUID> limitedHandles) {
        if (currentRuntime() == null) return;
        if (runtime.participant.match == null || runtime.participant.ended) return;
        runtime.exposures.actionExposureTick = runtime.exposures.tickCount;
        runtime.exposures.visibleActionTopics = java.util.Set.copyOf(topics);
        runtime.exposures.visibleAbilityControl = ability; runtime.exposures.visiblePromptControl = prompt;
        runtime.exposures.visibleLimitedHandles = java.util.Set.copyOf(limitedHandles);
        runtime.exposures.visibleTargetTopic = null;
        runtime.exposures.visibleTargetHandle = interaction.activeAbilityId();
        if (interaction.activeAbilityId() == null || interaction.pendingSubmission() || interaction.selectedCount() != 0
                || interaction.targetSpec() == null) return;
        runtime.exposures.visibleTargetTopic = switch (interaction.targetSpec().kind()) {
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
        if (currentRuntime() == null) return;
        var view = ClientGameState.view();
        if (!PROGRESS.loaded() || handle == null || runtime.participant.ended || view == null || !view.matchId().equals(runtime.participant.match)
                || !ClientRoomSession.token().equals(runtime.participant.connection)
                || view.abilities().stream().noneMatch(ability -> handle.equals(ability.instanceId()))) return;
        PROGRESS.practise(guesses ? automatic ? "target.guesses_auto" : "target.guesses"
            : automatic ? "target.list_auto" : "target.list");
    }

    public static boolean suppressGameplayShortcut(Screen screen, net.minecraft.client.input.KeyEvent event) {
        return false;
    }
    public static boolean suppressGameplayShortcut(Screen screen, net.minecraft.client.input.MouseButtonEvent event) {
        return false;
    }

    public static void participantViewAccepted(PlayerGameView previous, PlayerGameView view) {
        if (stopping) return;
        var token = ClientRoomSession.token();
        runtimeFor(token);
        var room = net.methanium.veiled.client.setup.ClientRoomState.view();
        UUID epoch = room == null ? null : room.roomEpoch();
        boolean sameScope = token.equals(runtime.participant.connection) && view.matchId().equals(runtime.participant.match) && view.selfId().equals(runtime.participant.viewer)
            && java.util.Objects.equals(epoch, runtime.participant.roomEpoch);
        if (!sameScope) {
            cancelActive();
            runtime.clearParticipant();
            runtime.participant.connection = token;
            runtime.participant.match = view.matchId();
            runtime.participant.viewer = view.selfId();
            runtime.participant.roomEpoch = epoch;
            screenChanged(Minecraft.getInstance().gui.screen());
        }
        String identity = view.ownRole() == null ? null : view.ownRole().id() + ":" + view.ownRole().team();
        if (!java.util.Objects.equals(runtime.participant.role, identity)) {
            if (sameScope && runtime.participant.role != null && identity != null) {
                runtime.participant.identityChanged = true;
                cancelActive();
            }
            runtime.participant.role = identity;
            runtime.exposures.roleVisible = false;
            runtime.exposures.roleReadVisible = false;
            runtime.exposures.roleLinkFollowed = false;
        }
        if (view.result() != null || view.phase() == MatchPhase.GAME_END) {
            runtime.participant.ended = true;
            cancelActive();
            return;
        }
        if (sameScope && previous != null && !previous.alive() && view.alive()) runtime.participant.revived = true;
        if (!view.alive()) runtime.participant.revived = false;
        if (sameScope && previous != null && previous.matchId().equals(view.matchId()) && previous.selfId().equals(view.selfId())
                && previous.round() == view.round() && OnboardingMatchContext.isNight(previous) && OnboardingMatchContext.isNight(view)
                && ClientNightInput.from(previous).pending() && !ClientNightInput.from(view).pending()) runtime.participant.nightCompleted = true;
        if (!OnboardingMatchContext.isNight(view) || ClientNightInput.from(view).pending()) runtime.participant.nightCompleted = false;
    }

    public static void letterVisible(LetterKind kind) {
        if (currentRuntime() == null) return;
        if (runtime.participant.match == null || runtime.participant.ended) return;
        runtime.exposures.exposedLetter = kind;
        runtime.exposures.letterExposureTick = runtime.exposures.tickCount;
        switch (kind) {
            case ROLE -> { runtime.exposures.roleVisible = true; runtime.exposures.roleReadVisible = true; }
            case TEAM_DOSSIER -> runtime.exposures.teamLetterVisible = true;
            case SAFE_CLAIMS -> runtime.exposures.safeClaimsVisible = true;
            default -> { }
        }
    }

    public static void roleDetailVisible(String roleId) {
        if (currentRuntime() == null) return;
        var view = ClientGameState.view();
        if (!runtime.participant.ended && view != null && view.matchId().equals(runtime.participant.match) && ClientRoomSession.token().equals(runtime.participant.connection)
                && view.ownRole() != null && view.ownRole().id().equals(roleId))
        {
            runtime.exposures.roleDetailExposureTick = runtime.exposures.tickCount;
            runtime.exposures.roleDetailScreen = Minecraft.getInstance().gui.screen();
            if (runtime.exposures.roleLinkFollowed) {
                PROGRESS.practise("role.read");
                runtime.exposures.roleLinkFollowed = false;
            }
            if (runtime.waitingForRoleLink && "role.read".equals(runtime.active)) {
                PROGRESS.practise("role.read");
                cancelActive();
            }
        }
    }

    public static void roleLinkSelected(String roleId) {
        if (currentRuntime() == null) return;
        var view = ClientGameState.view();
        if (view == null || !view.matchId().equals(runtime.participant.match) || view.ownRole() == null
                || !view.ownRole().id().equals(roleId) || !ClientRoomSession.token().equals(runtime.participant.connection)) return;
        runtime.exposures.roleLinkFollowed = true;
        if ("role.read".equals(runtime.active)) {
            cancelActive();
        }
    }

    public static void matchEnded(UUID matchId) {
        if (currentRuntime() == null) return;
        if (matchId != null && matchId.equals(runtime.participant.match)) { runtime.participant.ended = true; cancelActive(); }
        if (matchId != null && matchId.equals(runtime.audience.observerMatch)) { runtime.audience.observerEnded = true; cancelActive(); }
    }

    public static java.util.concurrent.CompletableFuture<Void> quiesce() {
        if (shutdown != null) return shutdown;
        stopping = true;
        clear();
        shutdown = java.util.concurrent.CompletableFuture.allOf(PROGRESS.quiesce(), OnboardingTracks.quiesce());
        return shutdown;
    }

    public static void clear() {
        if (runtime != null) runtime.close();
        runtime = null;
    }

    private static void tick(Minecraft client) {
        if (stopping) return;
        runtime();
        runtime.exposures.tickCount++;
        if (runtime.layoutFailed && runtime.active != null) {
            runtime.layoutDeferred.add(runtime.active);
            cancelActive();
        }
        runtime.layoutFailed = false;
        if (runtime.resourceGeneration != OnboardingTracks.generation()) {
            cancelActive();
            runtime.layoutDeferred.clear();
            runtime.resourceGeneration = OnboardingTracks.generation();
        }
        if (runtime.exposures.tickCount % 400 == 0) PROGRESS.retry();
        while (settings.consumeClick()) if (client.gui.screen() == null && PROGRESS.loaded()
                && OnboardingPolicy.visible(client) && OnboardingShortcutPolicy.available(settings))
            client.gui.setScreen(new OnboardingSettingsScreen(null));
        while (skip.consumeClick()) if (client.gui.screen() == null && OnboardingShortcutPolicy.available(skip)) dismiss();
        while (replayKey.consumeClick()) if (client.gui.screen() == null && OnboardingShortcutPolicy.available(replayKey)) replay();
        if (runtime.replayRequested && !(client.gui.screen() instanceof OnboardingSettingsScreen)) {
            runtime.replayRequested = false;
            replay();
        }
        if (client.gui.screen() instanceof OnboardingSettingsScreen) {
            cancelActive(); runtime.rendered = false; return;
        }
        if (runtime.audience.currentRecap(client, runtime.exposures.tickCount) && !resultInProgress()) {
            tickRecap(client);
            return;
        }
        if (net.methanium.veiled.client.session.ClientAudienceState.observing()) {
            tickObserver(client);
            return;
        }
        if (tickAuxiliarySurface(client)) return;
        if (runtime.audience.observerSession != null) {
            runtime.audience.clearObserver();
            cancelActive();
        }
        PlayerGameView view = ClientGameState.view();
        var room = net.methanium.veiled.client.setup.ClientRoomState.view();
        if (!PROGRESS.loaded() || !PROGRESS.preference("enabled") || OnboardingTracks.generation() == 0 || view == null || runtime.participant.ended || runtime.participant.match == null || !runtime.participant.match.equals(view.matchId())
                || !runtime.participant.connection.equals(ClientRoomSession.token())
                || net.methanium.veiled.client.session.ClientAudienceState.observing()
                || !java.util.Objects.equals(runtime.participant.roomEpoch, room == null ? null : room.roomEpoch())
                || room != null && (room.surface() != net.methanium.veiled.network.view.gameplay.publicview.PlayerSurface.ACTIVE_PARTICIPANT
                    || !runtime.participant.match.equals(room.matchId()))) { cancelActive(); runtime.rendered = false; return; }
        if (net.methanium.veiled.client.hud.ClientUiState.lastError() != null
                && runtime.surfaces.current("error.inbox") == null) {
            cancelActive(); runtime.rendered = false; return;
        }
        if (OnboardingPolicy.requiredInput(view) && runtime.active != null
                && !OnboardingPolicy.allowedDuringRequiredInput(runtime.active)) {
            cancelActive(); runtime.rendered = false;
        }
        if (runtime.exposures.currentWorkspace != null && runtime.exposures.bookWorkspaceTick > 0 && runtime.exposures.tickCount - runtime.exposures.bookWorkspaceTick <= 2) {
            if (!PROGRESS.practised("book.open")) PROGRESS.practise("book.open");
            if ("book.open".equals(runtime.active)) cancelActive();
        }
        if (runtime.exposures.inventoryExposed()) {
            if (!PROGRESS.practised("inventory.open")) PROGRESS.practise("inventory.open");
            runtime.exposures.workspaceExitPending = false;
            if ("inventory.open".equals(runtime.active) || "night.open_inventory".equals(runtime.active)) cancelActive();
        }
        if ("ability.find".equals(runtime.active) && runtime.scheduler.waitsForInteraction(runtime.activeToken)
                && net.methanium.veiled.client.screen.inventory.VeiledScreen.isActionSelector(client.gui.screen())
                && runtime.exposures.actionSurfaceExposed()) {
            PROGRESS.practise("ability.find");
            cancelActive();
        }
        runtime.participant.retiredTargets.removeIf(occurrence -> occurrence.round() != view.round());
        if (runtime.active != null && (runtime.activeToken == 0 || !runtime.scheduler.current(runtime.activeToken, view))) {
            if (runtime.participant.activeTarget != null && runtime.participant.retiredTargets.size() < 128 && view.abilities().stream().noneMatch(ability -> ability.instanceId().equals(runtime.participant.activeTarget.handle())
                    && ability.availableNow() && ability.selectedTarget() == null && !ability.selectionLocked()))
                runtime.participant.retiredTargets.add(runtime.participant.activeTarget);
            cancelActive();
        }
        runtime.scheduler.reconcile(view, runtime.triggers.candidates(view, client));
        String urgent = runtime.triggers.urgentCandidate(view);
        if (urgent != null && !urgent.equals(runtime.active) && runtime.scheduler.ready(urgent, view, client)) {
            cancelActive();
            startParticipant(view, urgent, OnboardingScheduler.Mode.AUTO);
        }
        if (runtime.waitingForNavigation && "role.read".equals(runtime.active))
            runtime.waitingForRoleLink = PROGRESS.preference("guidedNavigationEnabled") && runtime.anchors.current(Id.ROLE_LINK, client.gui.screen()) != null;
        if (OnboardingPresentation.advance(runtime, client, activeCurrent(runtime, client))) cancelActive();
        runtime.rendered = false;
        if (runtime.active != null || client.gui.overlay() != null) return;
        String next = runtime.scheduler.next(view, client);
        if (next != null) {
            startParticipant(view, next, OnboardingScheduler.Mode.AUTO);
            runtime.participant.activeTarget = next.startsWith("target.") && runtime.exposures.visibleTargetHandle != null
                ? new TargetOccurrence(runtime.exposures.visibleTargetHandle, view.round(), next) : null;
            runtime.participant.activeDocument = next.equals("document.read") ? runtime.exposures.physicalDocument : null;
        }
    }

    private static void startParticipant(PlayerGameView view, String clip, OnboardingScheduler.Mode mode) {
        start(clip, runtime.participant.scope());
        runtime.activeToken = runtime.scheduler.start(view, clip, mode);
    }

    private static void start(String clip, OnboardingScope scope) {
        runtime.active = clip;
        runtime.activeScope = scope;
        runtime.presentationGeneration++;
        runtime.visibleTicks = 0;
    }

    private static boolean tickAuxiliarySurface(Minecraft client) {
        var offered = runtime.surfaces.candidates(false);
        if (offered.isEmpty()) return false;
        if (runtime.active != null && !passivePresentationCurrent()) cancelActive();
        advancePassivePresentation(client);
        if (runtime.active == null && PROGRESS.loaded() && PROGRESS.preference("enabled")
                && OnboardingPolicy.visible(client)) {
            offered.stream().filter(clip -> {
                var exposure = runtime.surfaces.current(clip);
                return exposure != null && !runtime.deferred(exposure.scope(), clip, exposure.subject())
                    && !runtime.layoutDeferred.contains(clip) && OnboardingPresentation.hasOutput(clip, client) && !PROGRESS.covered(clip);
            }).findFirst().ifPresent(clip -> {
                    var exposure = runtime.surfaces.current(clip);
                    start(clip, exposure.scope());
                    runtime.passiveSubject = exposure.subject();
                });
        }
        return true;
    }

    private static boolean resultInProgress() {
        var participant = ClientGameState.view();
        var observer = net.methanium.veiled.client.session.ClientAudienceState.view();
        return participant != null && participant.phase() == MatchPhase.GAME_END
            || observer != null && observer.match().phase() == MatchPhase.GAME_END;
    }

    private static void tickRecap(Minecraft client) {
        if (!PROGRESS.loaded() || !PROGRESS.preference("enabled")) {
            cancelActive(); runtime.rendered = false; return;
        }
        if (runtime.active != null && (!runtime.active.equals("match.recap") || !passivePresentationCurrent())) cancelActive();
        advancePassivePresentation(client);
        if (runtime.active == null && OnboardingPolicy.visible(client) && !runtime.deferred(runtime.audience.recapScope, "match.recap", null) && !runtime.layoutDeferred.contains("match.recap")
                && OnboardingPresentation.hasOutput("match.recap", client) && !PROGRESS.covered("match.recap")) start("match.recap", runtime.audience.recapScope);
    }

    private static void tickObserver(Minecraft client) {
        var session = net.methanium.veiled.client.session.ClientAudienceState.observerSessionId();
        var observedMatch = net.methanium.veiled.client.session.ClientAudienceState.matchId();
        var owner = ClientRoomSession.token();
        var mode = net.methanium.veiled.client.session.ClientAudienceState.mode();
        if (!java.util.Objects.equals(runtime.audience.observerSession, session) || !java.util.Objects.equals(runtime.audience.observerMatch, observedMatch)
                || !java.util.Objects.equals(runtime.audience.observerConnection, owner) || runtime.audience.observerMode != mode) {
            runtime.audience.observerSession = session; runtime.audience.observerMatch = observedMatch; runtime.audience.observerConnection = owner;
            runtime.audience.observerEnded = false;
            runtime.audience.observerMode = mode;
            runtime.deferredPassive.clear();
            runtime.lastPresented = null;
            runtime.lastPresentedScope = null;
            runtime.replayRequested = false;
            runtime.audience.observerPortalTick = 0;
            cancelActive(); runtime.rendered = false;
        }
        if (!PROGRESS.loaded() || !PROGRESS.preference("enabled")
                || !runtime.audience.currentObserver(client)) {
            cancelActive();
            return;
        }
        if (runtime.active != null && !passivePresentationCurrent()) cancelActive();
        advancePassivePresentation(client);
        if (runtime.active == null && OnboardingPolicy.visible(client)) {
            if (runtime.audience.observerPortalTick > 0 && runtime.exposures.tickCount - runtime.audience.observerPortalTick <= 60 && !runtime.deferred(runtime.audience.observerScope(), "observer.portal", null) && !runtime.layoutDeferred.contains("observer.portal")
                    && OnboardingPresentation.hasOutput("observer.portal", client) && !PROGRESS.covered("observer.portal")) start("observer.portal", runtime.audience.observerScope());
            else if (!runtime.deferred(runtime.audience.observerScope(), "observer.enter", null) && !runtime.layoutDeferred.contains("observer.enter") && OnboardingPresentation.hasOutput("observer.enter", client) && !PROGRESS.covered("observer.enter")) start("observer.enter", runtime.audience.observerScope());
        }
    }

    static boolean preference(String name) { return PROGRESS.preference(name); }

    static void preference(String name, boolean value) {
        PROGRESS.preference(name, value);
        if (runtime != null && name.equals("guidedNavigationEnabled") && !value) runtime.waitingForRoleLink = false;
        if (name.equals("recordedNarrationEnabled") && !value && runtime != null) runtime.stopAudio();
        if (!PROGRESS.preference("enabled") || name.equals("subtitlesEnabled")) cancelActive();
    }

    static void resetProgress() {
        cancelActive();
        PROGRESS.reset(Minecraft.getInstance());
    }

    static void requestReplay() { if (currentRuntime() != null) runtime.replayRequested = true; }

    static boolean replayAvailable(Screen screen) {
        var current = currentRuntime();
        if (current == null || current.lastPresented == null || !PROGRESS.loaded() || !PROGRESS.preference("enabled")
               ) return false;
        return switch (current.lastPresentedScope) {
            case OnboardingScope.Participant participant -> participant.equals(current.participant.scope())
                && !current.participant.ended && current.exposures.currentParticipant();
            case OnboardingScope.Recap recap -> recap.equals(current.audience.recapScope) && current.audience.recapScreen == screen;
            case OnboardingScope.Observer observer -> observer.equals(current.audience.observerScope()) && !current.audience.observerEnded;
            case null, default -> false;
        };
    }

    static boolean replay() {
        var client = Minecraft.getInstance();
        if (!replayAvailable(client.gui.screen()) || !OnboardingPolicy.visible(client) || runtime.active != null) return false;
        String clip = runtime.lastPresented;
        if (!OnboardingPresentation.hasOutput(clip, client)) return false;
        if (runtime.lastPresentedScope instanceof OnboardingScope.Participant) {
            var view = ClientGameState.view();
            if (view == null || OnboardingPolicy.requiredInput(view) && !OnboardingPolicy.allowedDuringRequiredInput(clip)
                    || !runtime.triggers.relevant(clip, view)) return false;
            startParticipant(view, clip, OnboardingScheduler.Mode.REPLAY);
            return true;
        }
        if (runtime.lastPresentedScope instanceof OnboardingScope.Recap && runtime.audience.currentRecap(client, runtime.exposures.tickCount) && !resultInProgress()
                || runtime.lastPresentedScope instanceof OnboardingScope.Observer && runtime.audience.currentObserver(client)
                    && (!clip.equals("observer.portal") || runtime.audience.observerPortalTick > 0 && runtime.exposures.tickCount - runtime.audience.observerPortalTick <= 60)) {
            start(clip, runtime.lastPresentedScope);
            return true;
        }
        return false;
    }

    static boolean shortcutAvailable() { return skip != null && OnboardingShortcutPolicy.available(skip); }

    static boolean dismiss() {
        if (runtime == null || runtime.active == null || !runtime.token.equals(ClientRoomSession.token())
                || runtime.anchors.captionTick == 0 || runtime.exposures.tickCount - runtime.anchors.captionTick > 1 || !OnboardingPolicy.visible(Minecraft.getInstance())) return false;
        boolean current = runtime.activeToken == 0 ? passivePresentationCurrent() : runtime.scheduler.defer(runtime.activeToken);
        if (!current) return false;
        if (runtime.activeToken == 0 && runtime.deferredPassive.size() < 256)
            runtime.deferredPassive.add(new OnboardingRuntime.PassiveOccurrence(runtime.activeScope, runtime.active, runtime.passiveSubject));
        cancelActive();
        return true;
    }

    static boolean acknowledge() {
        if (runtime == null || !runtime.rendered) return false;
        String clip = runtime.active;
        if (!dismiss()) return false;
        PROGRESS.acknowledge(clip);
        return true;
    }

    public static void openHelp(Screen parent, String selectedClip) {
        var client = Minecraft.getInstance();
        if (parent instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?>) {
            parent.onClose();
            parent = null;
        }
        var help = new OnboardingHelpScreen(parent, "meeting.board".equals(selectedClip) ? "meeting.board_rules" : selectedClip);
        client.gui.setScreen(net.methanium.veiled.client.screen.setup.room.RoomNavigation.child(parent, help));
    }

    static boolean activeCurrent(OnboardingRuntime owner, Minecraft client) {
        if (owner != currentRuntime()) return false;
        return owner.activeToken != 0 ? owner.scheduler.current(owner.activeToken, ClientGameState.view())
            : passivePresentationCurrent();
    }

    private static boolean passivePresentationCurrent() {
        var client = Minecraft.getInstance();
        return switch (runtime.activeScope) {
            case OnboardingScope.Recap recap -> recap.equals(runtime.audience.recapScope)
                && runtime.audience.currentRecap(client, runtime.exposures.tickCount) && !resultInProgress();
            case OnboardingScope.Observer observer -> observer.equals(runtime.audience.observerScope())
                && runtime.audience.currentObserver(client) && (!"observer.portal".equals(runtime.active)
                    || runtime.audience.observerPortalTick > 0 && runtime.exposures.tickCount - runtime.audience.observerPortalTick <= 60);
            case OnboardingScope.Room ignored -> auxiliaryCurrent();
            case OnboardingScope.Editor ignored -> auxiliaryCurrent();
            case null, default -> false;
        };
    }

    private static boolean auxiliaryCurrent() {
        var exposure = runtime.surfaces.current(runtime.active);
        return exposure != null && exposure.scope().equals(runtime.activeScope)
            && java.util.Objects.equals(exposure.subject(), runtime.passiveSubject);
    }

    private static void cancelActive() {
        if (runtime == null) return;
        runtime.scheduler.cancel();
        runtime.stopAudio();
        runtime.audioAttempted = false;
        if (runtime.controls != null) runtime.controls.hide();
        runtime.controls = null;
        runtime.presentationGeneration++;
        runtime.active = null;
        runtime.activeScope = null;
        runtime.passiveSubject = null;
        runtime.participant.activeTarget = null;
        runtime.participant.activeDocument = null;
        runtime.waitingForRoleLink = false;
        runtime.waitingForNavigation = false;
        runtime.activeToken = 0;
        runtime.visibleTicks = 0;
        runtime.interactionWaitTicks = 0;
        runtime.rendered = false;
    }

    private static void advancePassivePresentation(Minecraft client) {
        if (OnboardingPresentation.advance(runtime, client, passivePresentationCurrent())) cancelActive();
        runtime.rendered = false;
    }
}
