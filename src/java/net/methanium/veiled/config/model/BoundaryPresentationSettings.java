package net.methanium.veiled.config.model;

// Client material parameters. The collision compiler uses its negotiated geometry contract.
public record BoundaryPresentationSettings(double opacity, int tintRgb, double contrast,
        double textureScale, double textureMotion, double innerRadius, double outerRadius, boolean reducedMotion) {
    public static final BoundaryPresentationSettings DEFAULT =
        new BoundaryPresentationSettings(.65, 0xA6CFFF, 1, 2, .08, .55, .95, false);

    public BoundaryPresentationSettings {
        if (!(opacity >= 0 && opacity <= 1) || tintRgb < 0 || tintRgb > 0xFFFFFF
                || !Double.isFinite(contrast) || contrast <= 0
                || !Double.isFinite(textureScale) || textureScale <= 0
                || !Double.isFinite(textureMotion)
                || !(innerRadius >= 0 && innerRadius < outerRadius) || !Double.isFinite(outerRadius)) {
            throw new IllegalArgumentException("Invalid boundary presentation settings");
        }
    }
}
