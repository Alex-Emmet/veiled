package net.methanium.veiled.infrastructure.navigation.search;

record NavigationPriority(double estimate, double cost) implements Comparable<NavigationPriority> {
    @Override public int compareTo(NavigationPriority other) {
        int distance = Double.compare(estimate, other.estimate);
        return distance == 0 ? Double.compare(cost, other.cost) : distance;
    }
}
