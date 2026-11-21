package net.methanium.veiled.position.boundary;

import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.geometry.RectangleArea;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static net.methanium.veiled.position.boundary.BoundaryCompilerTest.notch;
import static net.methanium.veiled.position.boundary.BoundaryCompilerTest.volume;
import static org.junit.jupiter.api.Assertions.*;

class BoundarySweepTest {
    private final BoundaryCompiler compiler = new BoundaryCompiler();

    @Test
    void rectangleClipsTheBodyThenSlides() {
        var plan = rectangle(compiler);
        var body = new BoundaryBox(8, 3, 9, 4);
        var move = plan.slide(body, new BoundaryVector(5, 4));

        assertEquals(1, move.delta().x(), 1e-6);
        assertEquals(4, move.delta().z(), 1e-12);
        assertEquals(2, move.legs().size());
        assertEquals(List.of(new BoundaryContact("rect", new BoundaryVector(1, 0))), move.contacts());
        assertFalse(move.budgetExhausted());
        assertTrace(plan, body, move);
    }

    @Test
    void simultaneousCornerBlocksBothNormals() {
        var plan = rectangle(compiler);
        var body = new BoundaryBox(8, 8, 9, 9);
        var move = plan.slide(body, new BoundaryVector(5, 5));

        assertEquals(Set.of(new BoundaryContact("rect", new BoundaryVector(1, 0)),
            new BoundaryContact("rect", new BoundaryVector(0, 1))), Set.copyOf(move.contacts()));
        assertEquals(1, move.delta().x(), 1e-6);
        assertEquals(1, move.delta().z(), 1e-6);
        assertEquals(1, move.legs().size());
        assertTrace(plan, body, move);
    }

    @Test
    void circleSweepUsesTheActualBodyAtALargeWorldOrigin() {
        double x = 20_000_000;
        double z = -20_000_000;
        var plan = compiler.compile(List.of(volume("circle", new CircularPlayArea(x, z, 3))));
        var body = new BoundaryBox(x + 1.5, z - 0.4, x + 2, z + 0.4);
        var request = new BoundaryVector(2, 0);
        var move = plan.slide(body, request);

        assertTrue(move.delta().x() > 0.9);
        assertTrue(move.delta().x() < 1);
        assertFalse(plan.canTraverse(body, request));
        assertTrace(plan, body, move);
    }

    @Test
    void continuousSweepRejectsCrossingTheNotchBetweenLegalPoses() {
        var plan = compiler.compile(List.of(volume("notch", notch(4))));
        var body = new BoundaryBox(2, 5, 3, 6);
        var request = new BoundaryVector(6, 2);

        assertTrue(plan.contains(body.moved(request)));
        assertFalse(plan.canTraverse(body, request));
        var move = plan.slide(body, request);
        assertEquals(1, move.delta().x(), 1e-6);
        assertEquals(2, move.delta().z(), 1e-12);
        assertTrace(plan, body, move);
    }

    @Test
    void forbiddenFaceAllowsTangentAndBlocksInwardMotion() {
        var plan = compiler.compile(List.of(volume("notch", notch(4))));
        var body = new BoundaryBox(3, 4, 4, 5);
        var tangent = new BoundaryVector(0, 2);

        assertTrue(plan.canTraverse(body, tangent));
        assertFalse(plan.canTraverse(body, new BoundaryVector(1, 2)));
        var move = plan.slide(body, new BoundaryVector(1, 2));
        assertEquals(tangent, move.delta());
        assertTrace(plan, body, move);

        var overlapping = body.moved(new BoundaryVector(Math.ulp(4.0), 0));
        assertFalse(plan.contains(overlapping));
        assertThrows(IllegalStateException.class, () -> plan.slide(overlapping, tangent));
    }

    @Test
    void intersectionsAggregateSimultaneousHitsFromDifferentOrigins() {
        var plan = compiler.compile(List.of(
            volume("east", new RectangleArea(-20, -20, 10, 30)),
            new BoundaryVolume("south", BoundaryReason.SEAT, new RectangleArea(0, 0, 20, 10),
                new VerticalPolicy.Unbounded())));
        var body = new BoundaryBox(7, 8, 8, 9);
        var move = plan.slide(body, new BoundaryVector(8, 4));

        assertEquals(Set.of(new BoundaryContact("east", new BoundaryVector(1, 0)),
            new BoundaryContact("south", new BoundaryVector(0, 1))), Set.copyOf(move.contacts()));
        assertEquals(2, move.delta().x(), 1e-6);
        assertEquals(1, move.delta().z(), 1e-6);
        assertTrace(plan, body, move);
    }

    @Test
    void tinyOutwardComponentCannotAccumulateAtRestingContact() {
        var plan = rectangle(compiler);
        var body = new BoundaryBox(9, 3, 10, 4);
        var request = new BoundaryVector(1e-10, 2);
        assertFalse(plan.canTraverse(body, request));

        var move = plan.slide(body, request);
        assertEquals(new BoundaryVector(0, 2), move.delta());
        assertTrace(plan, body, move);
    }

    @Test
    void roundedContactAtForbiddenRectangleRetainsTheSlide() {
        double wall = 42.96175243460077;
        double maxX = 3.4445138042262515;
        double dx = 78.02454848883755;
        double fraction = (wall - maxX) / dx;
        var body = new BoundaryBox(maxX - 1, 4, maxX, 5);
        var request = new BoundaryVector(dx, 2);
        var precise = new BoundaryCompiler(new BoundaryGeometryContract(1, 1.0 / 1024, 2048, 4096, 1e-15, 16));
        var plan = precise.compile(List.of(volume("notch", notch(wall))));

        assertTrue(body.moved(request.mul(fraction)).maxX() > wall);
        assertFalse(plan.contains(body.moved(request.mul(fraction))));
        var move = plan.slide(body, request);
        assertEquals(wall - maxX, move.delta().x(), 1e-12);
        assertEquals(2, move.delta().z(), 1e-12);
        assertTrue(body.moved(move.delta()).maxX() <= wall);
        assertTrace(plan, body, move);
    }

    @Test
    void exhaustedContactBudgetReturnsOnlyCheckedPrefix() {
        var limited = new BoundaryCompiler(new BoundaryGeometryContract(1, 1.0 / 1024, 2048, 4096, 1e-7, 1));
        var plan = rectangle(limited);
        var body = new BoundaryBox(8, 3, 9, 4);
        var move = plan.slide(body, new BoundaryVector(5, 4));
        assertTrue(move.budgetExhausted());
        assertEquals(1, move.legs().size());
        assertEquals(0.8, move.delta().z(), 1e-6);
        assertTrace(plan, body, move);
    }

    private static CompiledMovementPlan rectangle(BoundaryCompiler compiler) {
        return compiler.compile(List.of(volume("rect", new RectangleArea(0, 0, 10, 10))));
    }

    private static void assertTrace(CompiledMovementPlan plan, BoundaryBox start, BoundaryMove move) {
        var total = BoundaryVector.ZERO;
        for (var leg : move.legs()) {
            assertTrue(plan.canTraverse(start.moved(total), leg));
            assertTrue(plan.contains(start.moved(total.add(leg.mul(0.5)))));
            total = total.add(leg);
            assertTrue(plan.contains(start.moved(total)));
        }
        assertEquals(move.delta(), total);
        assertTrue(plan.contains(start.moved(move.delta())));
    }
}
