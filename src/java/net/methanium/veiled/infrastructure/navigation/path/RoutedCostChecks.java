package net.methanium.veiled.infrastructure.navigation.path;

public final class RoutedCostChecks {
    private RoutedCostChecks() {}

    static double distanceLowerBound(double distance, double cost) {
        double estimate = cost + distance;
        return Math.max(0, distance - PathJourneyPlanner.MAX_JOURNEY_SEARCH_WORK * (1e-9 + Math.ulp(estimate)));
    }

    static double reverseLowerBound(double remaining, double cost, long records) {
        return Math.max(0, remaining - Math.ulp(cost + remaining) * (4.0 * records));
    }

    public static boolean matches(double actual, double expected, long pieces) {
        if (pieces < 0 || !Double.isFinite(actual) || !Double.isFinite(expected) || actual < 0 || expected < 0) {
            return false;
        }
        if (pieces == 0) return actual == 0 && expected == 0;
        double tolerance = Math.ulp(expected) * pieces;
        return Double.isFinite(tolerance) && Math.abs(actual - expected) <= tolerance;
    }
}
