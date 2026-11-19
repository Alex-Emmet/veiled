package net.methanium.veiled.client.screen.book.workspace;

import net.methanium.veiled.client.screen.*;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.world.entity.HumanoidArm;
import org.junit.jupiter.api.Test;

class EnvelopeDockTest {
    private final ClientLetterPresentationStore presentation = new ClientLetterPresentationStore();
    private final AtomicLong clock = new AtomicLong();
    private final EnvelopeDock dock = new EnvelopeDock(presentation, clock::get);

    private EnvelopeDockLayout.Layout setup(int count, int width) {
        var models = EnvelopeDockLayoutTest.models(count);
        presentation.reconcile(models);
        models.forEach(model -> presentation.state(model.id()).close());
        dock.reconcile(models, width, 360, HumanoidArm.RIGHT);
        return EnvelopeDockLayout.calculate(models, width, 360, HumanoidArm.RIGHT, 0);
    }

    private void finishAnimation(double x, double y) {
        clock.addAndGet(LetterHoverAnimation.DURATION_NANOS + 1);
        dock.updateHover(x, y);
    }

    @Test
    void oldTriggerSustainsHoverButCannotOpenInvisibleEnvelope() {
        var rest = setup(1, 640).placements().getFirst().restingBounds();
        int x = rest.left() + 24;
        int y = rest.top() + 12;
        assertEquals("letter_0", dock.clickableAt(x, y));
        dock.updateHover(x, y);
        finishAnimation(x, y);
        assertNull(dock.clickableAt(x, y));
        finishAnimation(x, y);
        assertNull(dock.clickableAt(x, y));
        assertEquals("letter_0", dock.clickableAt(x, y - EnvelopeDockLayout.RAISE));
        dock.updateHover(x, y - EnvelopeDockLayout.RAISE);
        finishAnimation(x, y - EnvelopeDockLayout.RAISE);
        assertEquals("letter_0", dock.clickableAt(x, y - EnvelopeDockLayout.RAISE));
        dock.updateHover(0, 0);
        finishAnimation(0, 0);
        assertEquals("letter_0", dock.clickableAt(x, y));
        assertNull(dock.clickableAt(x, y - EnvelopeDockLayout.RAISE));
        assertNull(dock.clickableAt(x, 361));
    }

    @Test
    void pinningAndHoverAreIndependentAndSurviveDockReconstruction() {
        var rest = setup(1, 640).placements().getFirst().restingBounds();
        int x = rest.left() + 24;
        int y = rest.top() - 16;
        dock.togglePin("letter_0");
        dock.updateHover(0, 0);
        finishAnimation(0, 0);
        assertEquals("letter_0", dock.clickableAt(x, y));
        var rebuilt = new EnvelopeDock(presentation, clock::get);
        rebuilt.reconcile(EnvelopeDockLayoutTest.models(1), 640, 360, HumanoidArm.RIGHT);
        rebuilt.updateHover(0, 0);
        clock.addAndGet(LetterHoverAnimation.DURATION_NANOS + 1);
        rebuilt.updateHover(0, 0);
        assertEquals("letter_0", rebuilt.clickableAt(x, y));
        dock.updateHover(x, y);
        dock.togglePin("letter_0");
        finishAnimation(x, y);
        assertEquals("letter_0", dock.clickableAt(x, y));
        dock.updateHover(0, 0);
        finishAnimation(0, 0);
        assertNull(dock.clickableAt(x, y));
        dock.togglePin("letter_0");
        presentation.state("letter_0").open();
        assertFalse(presentation.state("letter_0").pinned);
        dock.reconcile(List.of(), 640, 360, HumanoidArm.RIGHT);
        assertNull(dock.clickableAt(x, rest.top() + 10));
    }

    @Test
    void raisingLowerEnvelopeKeepsFixedZOrderAndExposesItsUpperPixels() {
        var layout = setup(2, 640);
        dock.togglePin("letter_0");
        dock.updateHover(0, 0);
        finishAnimation(0, 0);
        var lower = layout.placements().getFirst();
        var upper = layout.placements().getLast();
        boolean checkedOverlap = false;
        boolean checkedExposed = false;
        for (int y = lower.restingBounds().top() - 60; y < 360; y++) {
            for (int x = lower.restingBounds().left(); x < upper.restingBounds().right(); x++) {
                var lowerPoint = EnvelopePose.animated(lower, 1).toLocal(lower.restingBounds(), x, y);
                var upperPoint = EnvelopePose.animated(upper, 0).toLocal(upper.restingBounds(), x, y);
                if (!lower.restingBounds().contains(lowerPoint.x, lowerPoint.y)) continue;
                if (upper.restingBounds().contains(upperPoint.x, upperPoint.y)) {
                    assertEquals("letter_1", dock.clickableAt(x, y));
                    checkedOverlap = true;
                } else {
                    assertEquals("letter_0", dock.clickableAt(x, y));
                    checkedExposed = true;
                }
            }
        }
        assertTrue(checkedOverlap);
        assertTrue(checkedExposed);
        assertEquals(layout, EnvelopeDockLayout.calculate(EnvelopeDockLayoutTest.models(2), 640, 360, HumanoidArm.RIGHT, 0));
    }

    @Test
    void scrollingPreservesPinsAndConsumesOnlyDockOverflow() {
        var layout = setup(30, 356);
        var rest = layout.placements().getLast().restingBounds();
        int x = rest.left() + 40;
        int y = rest.top() + 10;
        assertFalse(dock.scroll(0, 0, -1));
        assertTrue(dock.overflowing());
        dock.togglePin("letter_0");
        assertTrue(dock.scroll(x, y, -1));
        assertTrue(presentation.state("letter_0").pinned);
        assertTrue(dock.scrollBlocked());
        var pinned = layout.placements().getFirst().restingBounds();
        assertEquals("letter_0", dock.clickableAt(pinned.left() + 8, pinned.top() + 8));
        dock.togglePin("letter_0");
        for (int i = 0; i < 40; i++) assertTrue(dock.scroll(x, y, -1));
        assertEquals("letter_29", dock.clickableAt(x, y));
        assertFalse(dock.scroll(x, 361, -1));
    }

    @Test
    void compactAccessIsExposedAndMultiplePinsSurviveViewportResize() {
        setup(3, 640);
        dock.togglePin("letter_0");
        dock.togglePin("letter_2");
        dock.updateHover(0, 0);
        finishAnimation(0, 0);
        assertTrue(presentation.state("letter_0").pinned);
        assertTrue(presentation.state("letter_2").pinned);
        dock.reconcile(EnvelopeDockLayoutTest.models(3), 420, 360, HumanoidArm.RIGHT);
        assertTrue(dock.needsCompactAccess());
        dock.reconcile(EnvelopeDockLayoutTest.models(3), 40, 360, HumanoidArm.RIGHT);
        assertTrue(dock.needsCompactAccess());
    }
}
