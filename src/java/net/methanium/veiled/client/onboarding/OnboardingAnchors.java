package net.methanium.veiled.client.onboarding;

import java.util.List;
import java.util.function.BiPredicate;
import net.methanium.veiled.client.screen.widgets.UiRect;
import net.minecraft.client.gui.screens.Screen;

final class OnboardingAnchors {
    private OnboardingAnchors() {}

    static Screen anchorScreen;
    static List<UiRect> roleLinkBounds = List.of();
    static BiPredicate<Double, Double> roleLinkHit;
    static long anchorTick;
    static Screen seatScreen;
    static UiRect seatBounds;
    static long seatTick;
    static Screen selfSeatScreen;
    static UiRect selfSeatBounds;
    static long selfSeatTick;
    static Screen bookScreen;
    static UiRect bookBounds;
    static long bookTick;
    static Screen targetScreen;
    static UiRect targetBounds;
    static long targetTick;
    static Screen actionScreen;
    static UiRect actionBounds;
    static long actionAnchorTick;
    static Screen navigationScreen;
    static net.minecraft.client.gui.components.AbstractWidget navigationTarget;
    static UiRect navigationBounds;
    static long navigationTick;
    static Screen skipScreen;
    static UiRect skipBounds;
    static long skipTick;
    static long captionTick;

    static void clear() {
        anchorScreen = null; roleLinkBounds = List.of(); roleLinkHit = null;
        seatScreen = null; seatBounds = null; selfSeatScreen = null; selfSeatBounds = null; targetScreen = null; targetBounds = null;
        bookScreen = null; bookBounds = null;
        actionScreen = null; actionBounds = null; skipScreen = null; skipBounds = null; captionTick = 0;
        navigationScreen = null; navigationTarget = null; navigationBounds = null;
    }
}
