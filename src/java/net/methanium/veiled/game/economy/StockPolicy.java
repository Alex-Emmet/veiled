package net.methanium.veiled.game.economy;

public record StockPolicy(int initialStock, int maximumStock, int minimumRestock, int maximumRestock) {
    public StockPolicy {
        if (initialStock < 0 || maximumStock < initialStock || minimumRestock < 0
                || maximumRestock < minimumRestock) {
            throw new IllegalArgumentException("Invalid stock policy");
        }
    }
}
