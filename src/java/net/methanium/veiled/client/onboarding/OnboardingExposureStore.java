package net.methanium.veiled.client.onboarding;


import java.util.UUID;
import net.minecraft.client.gui.screens.Screen;
import net.methanium.veiled.client.session.ClientRoomSession;

import net.methanium.veiled.client.screen.letters.model.LetterKind;
import net.minecraft.client.Minecraft;

final class OnboardingExposureStore {
    private final OnboardingRuntime runtime;

    OnboardingExposureStore(OnboardingRuntime runtime) { this.runtime = runtime; }

    long tickCount;
    boolean roleVisible;
    boolean roleReadVisible;
    boolean teamLetterVisible;
    boolean safeClaimsVisible;
    boolean roleLinkFollowed;
    long letterExposureTick;
    LetterKind exposedLetter;
    long inventoryExposureTick;
    long bookControlExposureTick;
    long shopExposureTick;
    long shopCancellationExposureTick;
    long notebookExposureTick;
    long mapExposureTick;
    long roleDetailExposureTick;
    Screen roleDetailScreen;
    long actionExposureTick;
    String visibleTargetTopic;
    java.util.UUID visibleTargetHandle;
    java.util.Set<String> visibleActionTopics = java.util.Set.of();
    boolean visibleAbilityControl;
    boolean visiblePromptControl;
    java.util.Set<java.util.UUID> visibleLimitedHandles = java.util.Set.of();
    long pickupExposureTick;
    long itemActionsExposureTick;
    long itemThrowExposureTick;
    record DocumentExposure(net.minecraft.client.gui.screens.Screen screen, java.util.UUID id, long revision, long tick) {}
    DocumentExposure physicalDocument;
    long chatExposureTick;
    long rosterExposureTick;
    Screen rosterScreen;
    long neighborInformationTick;
    Screen neighborInformationScreen;
    long executionBoardTick;
    Screen executionBoardScreen;
    java.util.UUID limitedAbilityHandle;
    long limitedAbilityTick;
    Screen limitedAbilityScreen;
    long voteModifierTick;
    Screen voteModifierScreen;
    net.methanium.veiled.client.screen.book.BookWorkspaceToken referenceWorkspace;
    net.methanium.veiled.client.screen.book.BookWorkspaceToken currentWorkspace;
    long bookWorkspaceTick;
    boolean workspaceExitPending;
    long referenceLinkExposureTick;
    Screen referenceDetailScreen;

    boolean exposed(LetterKind kind) {
        return exposedLetter == kind && tickCount - letterExposureTick <= 2 && Minecraft.getInstance().gui.screen() != null;
    }

    boolean mapExposed() {
        return mapExposureTick > 0 && tickCount - mapExposureTick <= 2
            && Minecraft.getInstance().gui.screen() instanceof net.methanium.veiled.client.screen.cartography.viewer.MapViewerScreen;
    }

    boolean pickupExposed() {
        return pickupExposureTick > 0 && tickCount - pickupExposureTick <= 2 && Minecraft.getInstance().gui.screen() == null;
    }

    boolean itemActionsExposed() {
        return itemActionsExposureTick > 0 && tickCount - itemActionsExposureTick <= 2
            && Minecraft.getInstance().gui.screen() instanceof net.methanium.veiled.client.screen.inventory.VeiledScreen;
    }

    boolean itemThrowExposed() {
        var client = Minecraft.getInstance();
        return itemThrowExposureTick > 0 && tickCount - itemThrowExposureTick <= 300 && client.gui.screen() == null
            && client.player != null && !client.player.getMainHandItem().isEmpty()
            && net.methanium.veiled.client.item.ClientMatchItemControls.active()
            && net.methanium.veiled.client.item.GroundItemTargeting.currentTarget() == null
            && !net.methanium.veiled.client.photography.CameraViewfinderState.isAiming();
    }

    boolean physicalDocumentExposed() {
        return physicalDocument != null && physicalDocument.screen() == Minecraft.getInstance().gui.screen()
            && physicalDocument.tick() > 0 && tickCount - physicalDocument.tick() <= 2;
    }

    boolean voiceReady() {
        if (Minecraft.getInstance().gui.screen() != null
                || !net.methanium.veiled.client.voice.SvcClientUiAdapter.supported()
                || !net.methanium.veiled.client.voice.SvcClientUiAdapter.canToggleMicrophone()) return false;
        var status = net.methanium.veiled.infrastructure.voice.ClientVoiceStatusBridge.local();
        return status.connected() && !status.talking() && !status.pushToTalkPressed();
    }

    boolean chatExposed() {
        return chatExposureTick > 0 && tickCount - chatExposureTick <= 2
            && Minecraft.getInstance().gui.screen() instanceof net.minecraft.client.gui.screens.ChatScreen;
    }

    boolean rosterExposed() {
        return rosterScreen != null && rosterScreen == Minecraft.getInstance().gui.screen()
            && rosterExposureTick > 0 && tickCount - rosterExposureTick <= 2;
    }

    boolean neighborInformationExposed() {
        return neighborInformationScreen != null && neighborInformationScreen == Minecraft.getInstance().gui.screen()
            && neighborInformationTick > 0 && tickCount - neighborInformationTick <= 2;
    }

    boolean executionBoardExposed() {
        return inventoryExposed() && executionBoardScreen == Minecraft.getInstance().gui.screen()
            && executionBoardTick > 0 && tickCount - executionBoardTick <= 2;
    }

    boolean limitedAbilityExposed(net.methanium.veiled.network.view.gameplay.PlayerGameView view) {
        return actionSurfaceExposed() && limitedAbilityScreen == Minecraft.getInstance().gui.screen()
            && limitedAbilityHandle != null && visibleLimitedHandles.contains(limitedAbilityHandle)
            && limitedAbilityTick > 0 && tickCount - limitedAbilityTick <= 2
            && view.abilities().stream().anyMatch(ability -> limitedAbilityHandle.equals(ability.instanceId())
                && ability.availableNow() && ability.usesRemaining() >= 0);
    }

    boolean voteModifierExposed() {
        return voteModifierScreen != null && voteModifierScreen == Minecraft.getInstance().gui.screen()
            && voteModifierTick > 0 && tickCount - voteModifierTick <= 2;
    }

    boolean referenceLinkExposed() {
        return referenceDetailScreen != null && referenceDetailScreen == Minecraft.getInstance().gui.screen()
            && referenceLinkExposureTick > 0 && tickCount - referenceLinkExposureTick <= 2;
    }

    boolean roleDetailExposed() {
        return roleDetailScreen != null && roleDetailScreen == Minecraft.getInstance().gui.screen()
            && roleDetailExposureTick > 0 && tickCount - roleDetailExposureTick <= 2;
    }

    boolean notebookExposed() {
        return notebookExposureTick > 0 && tickCount - notebookExposureTick <= 2
            && Minecraft.getInstance().gui.screen() instanceof net.methanium.veiled.client.screen.notebook.NotebookScreen;
    }

    boolean shopExposed() {
        return shopExposureTick > 0 && tickCount - shopExposureTick <= 2
            && Minecraft.getInstance().gui.screen() instanceof net.methanium.veiled.client.screen.ShopScreen;
    }

    boolean shopCancellationExposed() {
        return shopExposed() && shopCancellationExposureTick > 0 && tickCount - shopCancellationExposureTick <= 2;
    }

    boolean inventoryExposed() {
        return inventoryExposureTick > 0 && tickCount - inventoryExposureTick <= 2
            && Minecraft.getInstance().gui.screen() instanceof net.methanium.veiled.client.screen.inventory.VeiledScreen;
    }

    boolean actionSurfaceExposed() {
        var screen = Minecraft.getInstance().gui.screen();
        return inventoryExposed() || screen != null && net.methanium.veiled.client.screen.inventory.VeiledScreen.isActionSelector(screen)
            && actionExposureTick > 0 && tickCount - actionExposureTick <= 2;
    }

    boolean bookControlExposed() {
        return inventoryExposed() && bookControlExposureTick > 0 && tickCount - bookControlExposureTick <= 2;
    }

    boolean currentParticipant() {
        var view = net.methanium.veiled.client.session.ClientGameState.view();
        var room = net.methanium.veiled.client.setup.ClientRoomState.view();
        return !runtime.participant.ended && runtime.participant.match != null && view != null && runtime.participant.match.equals(view.matchId()) && view.selfId().equals(runtime.participant.viewer)
            && ClientRoomSession.token().equals(runtime.participant.connection) && !net.methanium.veiled.client.session.ClientAudienceState.observing()
            && java.util.Objects.equals(runtime.participant.roomEpoch, room == null ? null : room.roomEpoch())
            && (room == null || room.surface() == net.methanium.veiled.network.view.gameplay.publicview.PlayerSurface.ACTIVE_PARTICIPANT
                && runtime.participant.match.equals(room.matchId()));
    }

    void screenInitialized(Screen screen) {
        if (roleDetailScreen == screen) roleDetailScreen = null;
        if (rosterScreen == screen) rosterScreen = null;
        if (neighborInformationScreen == screen) neighborInformationScreen = null;
        if (executionBoardScreen == screen) executionBoardScreen = null;
        if (limitedAbilityScreen == screen) limitedAbilityScreen = null;
        if (voteModifierScreen == screen) voteModifierScreen = null;
        if (referenceDetailScreen == screen) referenceDetailScreen = null;
        if (physicalDocument != null && physicalDocument.screen() == screen) physicalDocument = null;
    }

    void itemPickupVisible() {
        if (currentParticipant()) pickupExposureTick = tickCount;
    }

    void itemActionsVisible() {
        if (currentParticipant()) itemActionsExposureTick = tickCount;
    }

    void itemThrowStarted(UUID matchId) {
        if (matchId != null && matchId.equals(runtime.participant.match) && currentParticipant()) itemThrowExposureTick = tickCount;
    }

    void physicalDocumentVisible(Screen screen, UUID matchId, UUID documentId, long revision) {
        if (screen == null || screen != Minecraft.getInstance().gui.screen() || matchId == null || !matchId.equals(runtime.participant.match)
                || documentId == null || revision < 0 || !currentParticipant()) return;
        physicalDocument = new DocumentExposure(screen, documentId, revision, tickCount);
    }

    void chatAudienceVisible() {
        if (currentParticipant()) chatExposureTick = tickCount;
    }

    void rosterVisible() {
        if (currentParticipant()) { rosterScreen = Minecraft.getInstance().gui.screen(); rosterExposureTick = tickCount; }
    }

    void neighborInformationVisible() {
        if (currentParticipant()) { neighborInformationScreen = Minecraft.getInstance().gui.screen(); neighborInformationTick = tickCount; }
    }

    void executionBoardVisible(UUID matchId) {
        if (matchId != null && matchId.equals(runtime.participant.match) && currentParticipant()) {
            executionBoardScreen = Minecraft.getInstance().gui.screen(); executionBoardTick = tickCount;
        }
    }

    void limitedAbilityVisible(UUID handle) {
        if (handle != null && currentParticipant()) {
            limitedAbilityScreen = Minecraft.getInstance().gui.screen(); limitedAbilityHandle = handle; limitedAbilityTick = tickCount;
        }
    }

    void voteModifierVisible() {
        if (currentParticipant()) { voteModifierScreen = Minecraft.getInstance().gui.screen(); voteModifierTick = tickCount; }
    }

    void referenceLinkOpened(net.methanium.veiled.client.screen.book.BookWorkspaceToken workspace) {
        if (currentParticipant()) referenceWorkspace = workspace;
    }

    void referenceDetailVisible(net.methanium.veiled.client.screen.book.BookWorkspaceToken workspace) {
        if (workspace != null && workspace == referenceWorkspace && currentParticipant()) {
            referenceDetailScreen = Minecraft.getInstance().gui.screen(); referenceLinkExposureTick = tickCount;
        }
    }

    void bookWorkspaceVisible(net.methanium.veiled.client.screen.book.BookWorkspaceToken workspace) {
        if (workspace != null && workspace == currentWorkspace && currentParticipant()) bookWorkspaceTick = tickCount;
    }

    void shopVisible() {
        if (currentParticipant()) shopExposureTick = tickCount;
    }

    void shopCancellationVisible() {
        if (currentParticipant()) shopCancellationExposureTick = tickCount;
    }

    void notebookVisible(UUID matchId) {
        if (matchId != null && matchId.equals(runtime.participant.match) && currentParticipant()) notebookExposureTick = tickCount;
    }

    void mapVisible() {
        if (currentParticipant() && Minecraft.getInstance().gui.screen() instanceof net.methanium.veiled.client.screen.cartography.viewer.MapViewerScreen)
            mapExposureTick = tickCount;
    }

}
