package net.methanium.veiled.client.onboarding;

import static net.methanium.veiled.client.onboarding.OnboardingMatchContext.*;

import java.util.UUID;
import net.minecraft.client.gui.screens.Screen;
import net.methanium.veiled.client.session.ClientRoomSession;

import net.methanium.veiled.client.screen.letters.model.LetterKind;
import net.minecraft.client.Minecraft;

public final class OnboardingExposure {
    private OnboardingExposure() {}

    static long tickCount;
    static boolean roleVisible;
    static boolean roleReadVisible;
    static boolean teamLetterVisible;
    static boolean safeClaimsVisible;
    static boolean roleLinkFollowed;
    static long letterExposureTick;
    static LetterKind exposedLetter;
    static long inventoryExposureTick;
    static long bookControlExposureTick;
    static long shopExposureTick;
    static long shopCancellationExposureTick;
    static long notebookExposureTick;
    static long mapExposureTick;
    static long roleDetailExposureTick;
    static Screen roleDetailScreen;
    static long actionExposureTick;
    static String visibleTargetTopic;
    static java.util.UUID visibleTargetHandle;
    static java.util.Set<String> visibleActionTopics = java.util.Set.of();
    static boolean visibleAbilityControl;
    static boolean visiblePromptControl;
    static java.util.Set<java.util.UUID> visibleLimitedHandles = java.util.Set.of();
    static long pickupExposureTick;
    static long itemActionsExposureTick;
    static long itemThrowExposureTick;
    record DocumentExposure(net.minecraft.client.gui.screens.Screen screen, java.util.UUID id, long revision, long tick) {}
    static DocumentExposure physicalDocument;
    static long chatExposureTick;
    static long rosterExposureTick;
    static Screen rosterScreen;
    static long neighborInformationTick;
    static Screen neighborInformationScreen;
    static long executionBoardTick;
    static Screen executionBoardScreen;
    static java.util.UUID limitedAbilityHandle;
    static long limitedAbilityTick;
    static Screen limitedAbilityScreen;
    static long voteModifierTick;
    static Screen voteModifierScreen;
    static net.methanium.veiled.client.screen.book.BookWorkspaceToken referenceWorkspace;
    static net.methanium.veiled.client.screen.book.BookWorkspaceToken currentWorkspace;
    static long bookWorkspaceTick;
    static boolean workspaceExitPending;
    static long referenceLinkExposureTick;
    static Screen referenceDetailScreen;

    static void clear() {
        roleVisible = false; roleReadVisible = false; teamLetterVisible = false; safeClaimsVisible = false;
        roleLinkFollowed = false; exposedLetter = null; letterExposureTick = 0;
        inventoryExposureTick = 0; bookControlExposureTick = 0; shopExposureTick = 0; shopCancellationExposureTick = 0;
        notebookExposureTick = 0; mapExposureTick = 0; roleDetailExposureTick = 0;
        roleDetailScreen = null;
        actionExposureTick = 0; visibleTargetTopic = null; visibleTargetHandle = null; visibleActionTopics = java.util.Set.of();
        visibleAbilityControl = false; visiblePromptControl = false;
        visibleLimitedHandles = java.util.Set.of();
        pickupExposureTick = 0; itemActionsExposureTick = 0; itemThrowExposureTick = 0; chatExposureTick = 0; rosterExposureTick = 0;
        neighborInformationTick = 0; neighborInformationScreen = null; rosterScreen = null;
        executionBoardTick = 0; executionBoardScreen = null;
        limitedAbilityHandle = null; limitedAbilityTick = 0; limitedAbilityScreen = null;
        voteModifierTick = 0; voteModifierScreen = null;
        physicalDocument = null;
        referenceWorkspace = null; referenceLinkExposureTick = 0; referenceDetailScreen = null;
        currentWorkspace = null; bookWorkspaceTick = 0; workspaceExitPending = false;
    }

    static boolean exposed(LetterKind kind) {
        return exposedLetter == kind && tickCount - letterExposureTick <= 2 && Minecraft.getInstance().gui.screen() != null;
    }

    static boolean mapExposed() {
        return mapExposureTick > 0 && tickCount - mapExposureTick <= 2
            && Minecraft.getInstance().gui.screen() instanceof net.methanium.veiled.client.screen.cartography.viewer.MapViewerScreen;
    }

    static boolean pickupExposed() {
        return pickupExposureTick > 0 && tickCount - pickupExposureTick <= 2 && Minecraft.getInstance().gui.screen() == null;
    }

    static boolean itemActionsExposed() {
        return itemActionsExposureTick > 0 && tickCount - itemActionsExposureTick <= 2
            && Minecraft.getInstance().gui.screen() instanceof net.methanium.veiled.client.screen.inventory.VeiledScreen;
    }

    static boolean itemThrowExposed() {
        var client = Minecraft.getInstance();
        return itemThrowExposureTick > 0 && tickCount - itemThrowExposureTick <= 300 && client.gui.screen() == null
            && client.player != null && !client.player.getMainHandItem().isEmpty()
            && net.methanium.veiled.client.item.ClientMatchItemControls.active()
            && net.methanium.veiled.client.item.GroundItemTargeting.currentTarget() == null
            && !net.methanium.veiled.client.photography.CameraViewfinderState.isAiming();
    }

    static boolean physicalDocumentExposed() {
        return physicalDocument != null && physicalDocument.screen() == Minecraft.getInstance().gui.screen()
            && physicalDocument.tick() > 0 && tickCount - physicalDocument.tick() <= 2;
    }

    static boolean voiceReady() {
        if (Minecraft.getInstance().gui.screen() != null
                || !net.methanium.veiled.client.voice.SvcClientUiAdapter.supported()
                || !net.methanium.veiled.client.voice.SvcClientUiAdapter.canToggleMicrophone()) return false;
        var status = net.methanium.veiled.infrastructure.voice.ClientVoiceStatusBridge.local();
        return status.connected() && !status.talking() && !status.pushToTalkPressed();
    }

    static boolean chatExposed() {
        return chatExposureTick > 0 && tickCount - chatExposureTick <= 2
            && Minecraft.getInstance().gui.screen() instanceof net.minecraft.client.gui.screens.ChatScreen;
    }

    static boolean rosterExposed() {
        return rosterScreen != null && rosterScreen == Minecraft.getInstance().gui.screen()
            && rosterExposureTick > 0 && tickCount - rosterExposureTick <= 2;
    }

    static boolean neighborInformationExposed() {
        return neighborInformationScreen != null && neighborInformationScreen == Minecraft.getInstance().gui.screen()
            && neighborInformationTick > 0 && tickCount - neighborInformationTick <= 2;
    }

    static boolean executionBoardExposed() {
        return inventoryExposed() && executionBoardScreen == Minecraft.getInstance().gui.screen()
            && executionBoardTick > 0 && tickCount - executionBoardTick <= 2;
    }

    static boolean limitedAbilityExposed(net.methanium.veiled.network.view.gameplay.PlayerGameView view) {
        return actionSurfaceExposed() && limitedAbilityScreen == Minecraft.getInstance().gui.screen()
            && limitedAbilityHandle != null && visibleLimitedHandles.contains(limitedAbilityHandle)
            && limitedAbilityTick > 0 && tickCount - limitedAbilityTick <= 2
            && view.abilities().stream().anyMatch(ability -> limitedAbilityHandle.equals(ability.instanceId())
                && ability.availableNow() && ability.usesRemaining() >= 0);
    }

    static boolean voteModifierExposed() {
        return voteModifierScreen != null && voteModifierScreen == Minecraft.getInstance().gui.screen()
            && voteModifierTick > 0 && tickCount - voteModifierTick <= 2;
    }

    static boolean referenceLinkExposed() {
        return referenceDetailScreen != null && referenceDetailScreen == Minecraft.getInstance().gui.screen()
            && referenceLinkExposureTick > 0 && tickCount - referenceLinkExposureTick <= 2;
    }

    static boolean roleDetailExposed() {
        return roleDetailScreen != null && roleDetailScreen == Minecraft.getInstance().gui.screen()
            && roleDetailExposureTick > 0 && tickCount - roleDetailExposureTick <= 2;
    }

    static boolean notebookExposed() {
        return notebookExposureTick > 0 && tickCount - notebookExposureTick <= 2
            && Minecraft.getInstance().gui.screen() instanceof net.methanium.veiled.client.screen.notebook.NotebookScreen;
    }

    static boolean shopExposed() {
        return shopExposureTick > 0 && tickCount - shopExposureTick <= 2
            && Minecraft.getInstance().gui.screen() instanceof net.methanium.veiled.client.screen.ShopScreen;
    }

    static boolean shopCancellationExposed() {
        return shopExposed() && shopCancellationExposureTick > 0 && tickCount - shopCancellationExposureTick <= 2;
    }

    static boolean inventoryExposed() {
        return inventoryExposureTick > 0 && tickCount - inventoryExposureTick <= 2
            && Minecraft.getInstance().gui.screen() instanceof net.methanium.veiled.client.screen.inventory.VeiledScreen;
    }

    static boolean actionSurfaceExposed() {
        var screen = Minecraft.getInstance().gui.screen();
        return inventoryExposed() || screen != null && net.methanium.veiled.client.screen.inventory.VeiledScreen.isActionSelector(screen)
            && actionExposureTick > 0 && tickCount - actionExposureTick <= 2;
    }

    static boolean bookControlExposed() {
        return inventoryExposed() && bookControlExposureTick > 0 && tickCount - bookControlExposureTick <= 2;
    }

    private static boolean currentParticipant() {
        var view = net.methanium.veiled.client.session.ClientGameState.view();
        var room = net.methanium.veiled.client.setup.ClientRoomState.view();
        return !ended && match != null && view != null && match.equals(view.matchId()) && view.selfId().equals(viewer)
            && ClientRoomSession.token().equals(connection) && !net.methanium.veiled.client.session.ClientAudienceState.observing()
            && java.util.Objects.equals(roomEpoch, room == null ? null : room.roomEpoch())
            && (room == null || room.surface() == net.methanium.veiled.network.view.gameplay.publicview.PlayerSurface.ACTIVE_PARTICIPANT
                && match.equals(room.matchId()));
    }

    static void screenInitialized(Screen screen) {
        if (roleDetailScreen == screen) roleDetailScreen = null;
        if (rosterScreen == screen) rosterScreen = null;
        if (neighborInformationScreen == screen) neighborInformationScreen = null;
        if (executionBoardScreen == screen) executionBoardScreen = null;
        if (limitedAbilityScreen == screen) limitedAbilityScreen = null;
        if (voteModifierScreen == screen) voteModifierScreen = null;
        if (referenceDetailScreen == screen) referenceDetailScreen = null;
        if (physicalDocument != null && physicalDocument.screen() == screen) physicalDocument = null;
    }

    public static void itemPickupVisible() {
        if (currentParticipant()) pickupExposureTick = tickCount;
    }

    public static void itemActionsVisible() {
        if (currentParticipant()) itemActionsExposureTick = tickCount;
    }

    public static void itemThrowStarted(UUID matchId) {
        if (matchId != null && matchId.equals(match) && currentParticipant()) itemThrowExposureTick = tickCount;
    }

    public static void physicalDocumentVisible(Screen screen, UUID matchId, UUID documentId, long revision) {
        if (screen == null || screen != Minecraft.getInstance().gui.screen() || matchId == null || !matchId.equals(match)
                || documentId == null || revision < 0 || !currentParticipant()) return;
        physicalDocument = new OnboardingExposure.DocumentExposure(screen, documentId, revision, tickCount);
    }

    public static void chatAudienceVisible() {
        if (currentParticipant()) chatExposureTick = tickCount;
    }

    public static void rosterVisible() {
        if (currentParticipant()) { rosterScreen = Minecraft.getInstance().gui.screen(); rosterExposureTick = tickCount; }
    }

    public static void neighborInformationVisible() {
        if (currentParticipant()) { neighborInformationScreen = Minecraft.getInstance().gui.screen(); neighborInformationTick = tickCount; }
    }

    public static void executionBoardVisible(UUID matchId) {
        if (matchId != null && matchId.equals(match) && currentParticipant()) {
            executionBoardScreen = Minecraft.getInstance().gui.screen(); executionBoardTick = tickCount;
        }
    }

    public static void limitedAbilityVisible(UUID handle) {
        if (handle != null && currentParticipant()) {
            limitedAbilityScreen = Minecraft.getInstance().gui.screen(); limitedAbilityHandle = handle; limitedAbilityTick = tickCount;
        }
    }

    public static void voteModifierVisible() {
        if (currentParticipant()) { voteModifierScreen = Minecraft.getInstance().gui.screen(); voteModifierTick = tickCount; }
    }

    public static void referenceLinkOpened(net.methanium.veiled.client.screen.book.BookWorkspaceToken workspace) {
        if (currentParticipant()) referenceWorkspace = workspace;
    }

    public static void referenceDetailVisible(net.methanium.veiled.client.screen.book.BookWorkspaceToken workspace) {
        if (workspace != null && workspace == referenceWorkspace && currentParticipant()) {
            referenceDetailScreen = Minecraft.getInstance().gui.screen(); referenceLinkExposureTick = tickCount;
        }
    }

    public static void bookWorkspaceVisible(net.methanium.veiled.client.screen.book.BookWorkspaceToken workspace) {
        if (workspace != null && workspace == currentWorkspace && currentParticipant()) bookWorkspaceTick = tickCount;
    }

    public static void shopVisible() {
        if (currentParticipant()) shopExposureTick = tickCount;
    }

    public static void shopCancellationVisible() {
        if (currentParticipant()) shopCancellationExposureTick = tickCount;
    }

    public static void notebookVisible(UUID matchId) {
        if (matchId != null && matchId.equals(match) && currentParticipant()) notebookExposureTick = tickCount;
    }

    public static void mapVisible() {
        if (currentParticipant() && Minecraft.getInstance().gui.screen() instanceof net.methanium.veiled.client.screen.cartography.viewer.MapViewerScreen)
            mapExposureTick = tickCount;
    }

}
