package net.methanium.veiled.infrastructure.navigation.path;

public final class RoutedCostChecks {
    private RoutedCostChecks() {}

    public static boolean matches(double actual, double expected, long pieces) {
        if (pieces < 0 || !Double.isFinite(actual) || !Double.isFinite(expected) || actual < 0 || expected < 0) {
            return false;
        }
        if (pieces == 0) return actual == 0 && expected == 0;
        double tolerance = Math.ulp(expected) * pieces;
        return Double.isFinite(tolerance) && Math.abs(actual - expected) <= tolerance;
    }
}
