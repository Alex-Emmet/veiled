package net.methanium.veiled.game.economy;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.methanium.veiled.game.GameRandom;

public final class IncomeService {
    private static final int[] SUPPLEMENTS = {0, 5, 10, 15, 20};
    private static final int[] NORMAL_WEIGHTS = {6, 5, 4, 3, 2};
    private static final int[] BONUS_WEIGHTS = {2, 3, 4, 5, 6};

    private final int minimumPayment;
    private final GameRandom random;
    private final WalletService wallets;
    private final Map<UUID, Integer> compensationDay = new HashMap<>();
    private final Map<UUID, Integer> lastPaidDay = new HashMap<>();

    public IncomeService(int minimumPayment, GameRandom random, WalletService wallets) {
        if (minimumPayment < 0) throw new IllegalArgumentException("Negative minimum payment");
        this.minimumPayment = minimumPayment;
        this.random = random;
        this.wallets = wallets;
    }

    public int payForDay(UUID player, int day) {
        return payForDay(player, day, false);
    }

    public int payForDay(UUID player, int day, boolean roleBonus) {
        if (day < 1) throw new IllegalArgumentException("Day must be positive");
        Integer previous = lastPaidDay.putIfAbsent(player, day);
        if (previous != null) {
            if (previous == day) return 0;
            if (previous > day) throw new IllegalStateException("Income day moved backwards");
            lastPaidDay.put(player, day);
        }
        boolean compensation = roleBonus || compensationDay.getOrDefault(player, 0) <= day
            && compensationDay.containsKey(player);
        int[] weights = compensation ? BONUS_WEIGHTS : NORMAL_WEIGHTS;
        int totalWeight = 0;
        for (int weight : weights) totalWeight += weight;
        int draw = random.betweenInclusive(0, totalWeight - 1);
        int supplement = 0;
        for (int index = 0; index < weights.length; index++) {
            draw -= weights[index];
            if (draw < 0) {
                supplement = SUPPLEMENTS[index];
                break;
            }
        }
        if (compensationDay.getOrDefault(player, Integer.MAX_VALUE) <= day) compensationDay.remove(player);
        int payment = Math.addExact(minimumPayment, supplement);
        wallets.credit(player, payment);
        return payment;
    }

    public void scheduleCompensation(UUID player, int day) {
        compensationDay.merge(player, day, Math::min);
    }
}
