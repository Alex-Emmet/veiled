package net.methanium.veiled.client.screen.book.workspace;

import net.methanium.veiled.client.screen.*;
import net.methanium.veiled.client.screen.letters.model.LetterKind;
import net.methanium.veiled.client.screen.letters.model.LetterModel;

import net.methanium.veiled.client.screen.widgets.UiRect;
import net.methanium.veiled.client.screen.inventory.HotbarInventoryScreen;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import java.util.stream.IntStream;
import net.minecraft.world.entity.HumanoidArm;
import org.junit.jupiter.api.Test;

class EnvelopeDockLayoutTest {
    static List<LetterModel> models(int count) {
        return IntStream.range(0, count).mapToObj(i -> new LetterModel("letter_" + i,
            LetterKind.ROLE_INFORMATION, List.of())).toList();
    }

    @Test
    void prefersRightAndReservesOffhandForEitherMainArm() {
        for (var arm : HumanoidArm.values()) {
            var layout = EnvelopeDockLayout.calculate(models(3), 800, 360, arm, 0);
            assertFalse(layout.aboveHotbar());
            assertEquals(HotbarInventoryScreen.chromeBounds(800, 0, arm).right() + EnvelopeDockLayout.HOTBAR_GAP,
                layout.placements().getFirst().restingBounds().left());
            assertEquals(EnvelopeDockLayout.PREFERRED_STEP, layout.horizontalStep());
            assertTrue(layout.placements().get(1).restingBounds().left() < layout.placements().getFirst().restingBounds().right());
        }
    }

    @Test
    void usesLeftWhenOffhandMakesRightTooSmall() {
        var layout = EnvelopeDockLayout.calculate(models(1), 420, 240, HumanoidArm.RIGHT, 0);
        assertFalse(layout.aboveHotbar());
        assertTrue(layout.placements().getFirst().restingBounds().right()
            <= HotbarInventoryScreen.chromeBounds(420, 0, HumanoidArm.RIGHT).left() - EnvelopeDockLayout.HOTBAR_GAP);
    }

    @Test
    void overflowingDockKeepsPreferredSideInStableOrder() {
        var models = models(30);
        var layout = EnvelopeDockLayout.calculate(models, 420, 180, HumanoidArm.RIGHT, 0);
        assertFalse(layout.aboveHotbar());
        assertEquals(180, layout.clip().bottom());
        assertTrue(layout.placements().size() < models.size());
        assertTrue(layout.horizontalStep() >= EnvelopeDockLayout.MIN_STEP);
        var end = EnvelopeDockLayout.calculate(models, 420, 180, HumanoidArm.RIGHT, 100);
        assertEquals(models.getLast(), end.placements().getLast().model());
        assertEquals(models.subList(end.firstVisible(), models.size()), end.placements().stream().map(EnvelopeDockLayout.Placement::model).toList());
        for (var placed : end.placements()) {
            var bounds = placed.restingBounds();
            assertTrue(bounds.left() >= EnvelopeDockLayout.SCREEN_MARGIN);
            assertTrue(bounds.right() <= 420 - EnvelopeDockLayout.SCREEN_MARGIN);
            assertEquals(40, end.clip().bottom() - bounds.top());
            assertTrue(bounds.top() + EnvelopeRenderer.SEAL_Y + EnvelopeRenderer.SEAL_SIZE <= end.clip().bottom());
        }
    }

    @Test
    void fallbackOnlyUsedWhenNeitherSideFitsAndCompactAccessWhenNoEnvelopeFits() {
        var fallback = EnvelopeDockLayout.calculate(models(30), 280, 180, HumanoidArm.RIGHT, 0);
        assertTrue(fallback.aboveHotbar());
        assertFalse(fallback.placements().isEmpty());
        assertEquals(HotbarInventoryScreen.chromeBounds(0, 180, HumanoidArm.RIGHT).top(), fallback.clip().bottom());
        assertTrue(EnvelopeDockLayout.calculate(models(1), 40, 100, HumanoidArm.RIGHT, 0).compact());
        assertFalse(EnvelopeDockLayout.calculate(List.of(), 40, 100, HumanoidArm.RIGHT, 0).compact());
        var one = EnvelopeDockLayout.calculate(models(1), 420, 180, HumanoidArm.RIGHT, 0);
        var many = EnvelopeDockLayout.calculate(models(30), 420, 180, HumanoidArm.RIGHT, 0);
        assertEquals(one.placements().getFirst().restingBounds(), many.placements().getFirst().restingBounds());
    }

    @Test
    void poseIsDeterministicAndLiftRespectsShortScreens() {
        var models = models(1);
        var first = EnvelopeDockLayout.calculate(models, 640, 360, HumanoidArm.RIGHT, 0).placements().getFirst();
        var rebuilt = EnvelopeDockLayout.calculate(models, 640, 360, HumanoidArm.RIGHT, 0).placements().getFirst();
        assertEquals(EnvelopePose.animated(first, 1), EnvelopePose.animated(rebuilt, 1));
        assertEquals(-EnvelopeDockLayout.RAISE, EnvelopePose.animated(first, 1).offsetY());
        assertNotEquals(EnvelopePose.animated(first, 0).rotation(), EnvelopePose.animated(first, 1).rotation());
        var shortPlacement = new EnvelopeDockLayout.Placement(models.getFirst(), new UiRect(0, 10, 64, 58));
        assertEquals(-8, EnvelopePose.animated(shortPlacement, 1).offsetY());
        assertTrue(EnvelopeDockLayout.calculate(models, 40, 100, HumanoidArm.RIGHT, 0).placements().isEmpty());
        assertTrue(EnvelopeDockLayout.calculate(List.of(), 320, 180, HumanoidArm.RIGHT, 0).placements().isEmpty());
    }
}
