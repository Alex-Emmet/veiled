package net.methanium.veiled.game.economy;

import java.util.HashMap;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.UUID;
import net.methanium.veiled.game.RandomDomain;

public final class IncomeService {
    private final IncomePolicy policy;
    private final long matchSeed;
    private final WalletService wallets;
    private final Map<UUID, Integer> compensationDay = new HashMap<>();
    private final Map<UUID, Integer> lastPaidDay = new HashMap<>();

    public IncomeService(IncomePolicy policy, long matchSeed, WalletService wallets) {
        this.policy = policy;
        this.matchSeed = matchSeed;
        this.wallets = wallets;
    }

    public int payForDay(UUID player, int day) { return payForDay(player, day, false); }

    public int payForDay(UUID player, int day, boolean roleBonus) {
        if (day < 1) throw new IllegalArgumentException("Day must be positive");
        Integer previous = lastPaidDay.putIfAbsent(player, day);
        if (previous != null) {
            if (previous == day) return 0;
            if (previous > day) throw new IllegalStateException("Income day moved backwards");
            lastPaidDay.put(player, day);
        }
        boolean compensation = roleBonus || compensationDay.getOrDefault(player, Integer.MAX_VALUE) <= day;
        int supplement = selectSupplement(player, day, compensation);
        if (compensation) compensationDay.remove(player);
        int payment = Math.addExact(policy.minimumDailyIncome(), supplement);
        wallets.credit(player, payment);
        return payment;
    }

    public void scheduleCompensation(UUID player, int day) { compensationDay.merge(player, day, Math::min); }

    private int selectSupplement(UUID player, int day, boolean bonus) {
        var weights = bonus ? policy.bonusWeights() : policy.normalWeights();
        int total = Math.toIntExact(weights.stream().mapToLong(Integer::longValue).sum());
        long key = matchSeed ^ player.getMostSignificantBits()
            ^ Long.rotateLeft(player.getLeastSignificantBits(), 17) ^ (0x9E3779B97F4A7C15L * day);
        int draw = new SplittableRandom(RandomDomain.ECONOMY.seed(key)).nextInt(total);
        for (int index = 0; index < weights.size(); index++) {
            draw -= weights.get(index);
            if (draw < 0) return policy.supplements().get(index);
        }
        throw new IllegalStateException("Invalid income weights");
    }
}
