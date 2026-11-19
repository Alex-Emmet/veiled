package net.methanium.veiled.game.items.economy;

import java.util.List;

public record IncomePolicy(int minimumDailyIncome, List<Integer> supplements,
        List<Integer> normalWeights, List<Integer> bonusWeights) {
    public IncomePolicy {
        supplements = List.copyOf(supplements);
        normalWeights = List.copyOf(normalWeights);
        bonusWeights = List.copyOf(bonusWeights);
        if (minimumDailyIncome < 0 || supplements.isEmpty()
                || supplements.size() != normalWeights.size()
                || supplements.size() != bonusWeights.size()
                || supplements.stream().anyMatch(value -> value < 0)
                || normalWeights.stream().anyMatch(weight -> weight <= 0)
                || bonusWeights.stream().anyMatch(weight -> weight <= 0)
                || normalWeights.stream().mapToLong(Integer::longValue).sum() > Integer.MAX_VALUE
                || bonusWeights.stream().mapToLong(Integer::longValue).sum() > Integer.MAX_VALUE
                || (long) minimumDailyIncome + supplements.stream().mapToInt(Integer::intValue).max().orElse(0)
                    > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Invalid income policy");
        }
    }

    public static IncomePolicy standard(int minimumDailyIncome) {
        return new IncomePolicy(minimumDailyIncome, List.of(0, 2, 4, 6, 8),
            List.of(6, 5, 4, 3, 2), List.of(2, 3, 4, 5, 6));
    }
}
