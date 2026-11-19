package net.methanium.veiled.game.items.economy;

public record StockPolicy(int baseInitial, int extraPerPlayerBlock, int playersPerBlock, int maximumStock,
        int minimumRestock, int maximumRestock, int restockEveryDays) {
    public StockPolicy {
        if (baseInitial < 0 || extraPerPlayerBlock < 0 || playersPerBlock < 1 || maximumStock < baseInitial
                || minimumRestock < 0 || maximumRestock < minimumRestock || restockEveryDays < 1) {
            throw new IllegalArgumentException("Invalid stock policy");
        }
    }

    public int initialFor(int participants) {
        if (participants < 1) throw new IllegalArgumentException("Invalid participant count");
        long extra = (long) ((participants - 1) / playersPerBlock) * extraPerPlayerBlock;
        return (int) Math.min(maximumStock, (long) baseInitial + extra);
    }

    public boolean shouldRestock(int day) { return day > 1 && (day - 1) % restockEveryDays == 0; }
}
