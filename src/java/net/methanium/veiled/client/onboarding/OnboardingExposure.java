package net.methanium.veiled.client.onboarding;

import java.util.UUID;
import net.methanium.veiled.client.screen.book.BookWorkspaceToken;
import net.minecraft.client.gui.screens.Screen;

public final class OnboardingExposure {
    private OnboardingExposure() {}

    public static void participantTopic(Screen screen, String clip, Object subject) {
        var runtime = ClientOnboarding.currentRuntime();
        if (runtime != null) runtime.surfaces.expose(runtime.participant.scope(), screen, clip, subject);
    }

    public static void roomTopic(Screen screen, String clip, Object subject) {
        var runtime = ClientOnboarding.currentRuntime();
        var room = net.methanium.veiled.client.setup.ClientRoomState.view();
        if (runtime != null && room != null)
            runtime.surfaces.expose(new net.methanium.veiled.client.onboarding.model.OnboardingScope.Room(
                runtime.token, room.roomEpoch()), screen, clip, subject);
    }

    public static void editorTopic(Screen screen, String clip, Object subject) {
        var runtime = ClientOnboarding.currentRuntime();
        var editor = net.methanium.veiled.client.editor.ClientMapEditorState.view();
        if (runtime != null && editor != null)
            runtime.surfaces.expose(new net.methanium.veiled.client.onboarding.model.OnboardingScope.Editor(
                runtime.token, editor.sessionId(), editor.mapId()), screen, clip, subject);
    }

    public static void itemPickupVisible() {
        var runtime = ClientOnboarding.currentRuntime();
        if (runtime != null) runtime.exposures.itemPickupVisible();
    }

    public static void itemActionsVisible() {
        var runtime = ClientOnboarding.currentRuntime();
        if (runtime != null) runtime.exposures.itemActionsVisible();
    }

    public static void itemThrowStarted(UUID matchId) {
        var runtime = ClientOnboarding.currentRuntime();
        if (runtime != null) runtime.exposures.itemThrowStarted(matchId);
    }

    public static void physicalDocumentVisible(Screen screen, UUID matchId, UUID documentId, long revision) {
        var runtime = ClientOnboarding.currentRuntime();
        if (runtime != null) runtime.exposures.physicalDocumentVisible(screen, matchId, documentId, revision);
    }

    public static void chatAudienceVisible() {
        var runtime = ClientOnboarding.currentRuntime();
        if (runtime != null) runtime.exposures.chatAudienceVisible();
    }

    public static void rosterVisible() {
        var runtime = ClientOnboarding.currentRuntime();
        if (runtime != null) runtime.exposures.rosterVisible();
    }

    public static void neighborInformationVisible() {
        var runtime = ClientOnboarding.currentRuntime();
        if (runtime != null) runtime.exposures.neighborInformationVisible();
    }

    public static void executionBoardVisible(UUID matchId) {
        var runtime = ClientOnboarding.currentRuntime();
        if (runtime != null) runtime.exposures.executionBoardVisible(matchId);
    }

    public static void limitedAbilityVisible(UUID handle) {
        var runtime = ClientOnboarding.currentRuntime();
        if (runtime != null) runtime.exposures.limitedAbilityVisible(handle);
    }

    public static void voteModifierVisible() {
        var runtime = ClientOnboarding.currentRuntime();
        if (runtime != null) runtime.exposures.voteModifierVisible();
    }

    public static void referenceLinkOpened(BookWorkspaceToken workspace) {
        var runtime = ClientOnboarding.currentRuntime();
        if (runtime != null) runtime.exposures.referenceLinkOpened(workspace);
    }

    public static void referenceDetailVisible(BookWorkspaceToken workspace) {
        var runtime = ClientOnboarding.currentRuntime();
        if (runtime != null) runtime.exposures.referenceDetailVisible(workspace);
    }

    public static void bookWorkspaceVisible(BookWorkspaceToken workspace) {
        var runtime = ClientOnboarding.currentRuntime();
        if (runtime != null) runtime.exposures.bookWorkspaceVisible(workspace);
    }

    public static void shopVisible() {
        var runtime = ClientOnboarding.currentRuntime();
        if (runtime != null) runtime.exposures.shopVisible();
    }

    public static void shopCancellationVisible() {
        var runtime = ClientOnboarding.currentRuntime();
        if (runtime != null) runtime.exposures.shopCancellationVisible();
    }

    public static void notebookVisible(UUID matchId) {
        var runtime = ClientOnboarding.currentRuntime();
        if (runtime != null) runtime.exposures.notebookVisible(matchId);
    }

    public static void mapVisible() {
        var runtime = ClientOnboarding.currentRuntime();
        if (runtime != null) runtime.exposures.mapVisible();
    }
}
