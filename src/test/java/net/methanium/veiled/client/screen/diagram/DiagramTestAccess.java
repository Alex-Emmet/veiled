package net.methanium.veiled.client.screen.diagram;

public final class DiagramTestAccess {
    private DiagramTestAccess() {}
    public record Center(double centerX, double centerY) {}
    public static Center center(DiagramViewport viewport) {
        var layout = PlayerDiagramLayout.calculate(viewport.left(), viewport.top(), viewport.right(), viewport.bottom(), 15, 3);
        return new Center(layout.centerX(), layout.centerY());
    }
}
