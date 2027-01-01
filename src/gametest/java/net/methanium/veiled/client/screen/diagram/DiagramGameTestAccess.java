package net.methanium.veiled.client.screen.diagram;

public final class DiagramGameTestAccess {
    private DiagramGameTestAccess() {}
    public static double[] seatCenter(DiagramViewport viewport, int seatCount, int executionSlots, int seat) {
        var layout = PlayerDiagramLayout.calculate(viewport, seatCount, executionSlots);
        var point = layout.seats().get(seat);
        return new double[] {point.centerX(), point.centerY()};
    }
}
