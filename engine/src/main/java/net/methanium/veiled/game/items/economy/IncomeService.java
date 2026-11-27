package net.methanium.veiled.game.items.economy;

import net.methanium.veiled.game.session.random.*;

import java.util.HashMap;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.UUID;
import net.methanium.veiled.game.session.random.RandomDomain;
import net.methanium.veiled.game.history.economy.DailyIncomeTransferRecord;

public final class IncomeService {
    private final IncomePolicy policy;
    private final long matchSeed;
    private final WalletService wallets;
    private final Map<UUID, Integer> compensationDay = new HashMap<>();
    private final Map<UUID, Integer> lastPaidDay = new HashMap<>();
    private java.util.function.BiFunction<UUID, Integer, UUID> destination = (payer, day) -> payer;
    private java.util.function.Consumer<DailyIncomeTransferRecord> transfers = fact -> {};
    public void routeDailyIncome(java.util.function.BiFunction<UUID, Integer, UUID> destination,
            java.util.function.Consumer<DailyIncomeTransferRecord> transfers) {
        this.destination = java.util.Objects.requireNonNull(destination);
        this.transfers = java.util.Objects.requireNonNull(transfers);
    }

    public IncomeService(IncomePolicy policy, long matchSeed, WalletService wallets) {
        this.policy = policy;
        this.matchSeed = matchSeed;
        this.wallets = wallets;
    }

    public DayPayments beginDay(int day, Map<UUID, Boolean> bonuses) {
        return new DayPayments(day, bonuses);
    }

    public final class DayPayments {
        private final int day;
        private final java.util.List<Map.Entry<UUID, Boolean>> recipients;
        private int index;

        private DayPayments(int day, Map<UUID, Boolean> bonuses) {
            this.day = day;
            recipients = bonuses.entrySet().stream().sorted(Map.Entry.comparingByKey())
                .map(entry -> Map.entry(entry.getKey(), entry.getValue()
                    || compensationDay.getOrDefault(entry.getKey(), Integer.MAX_VALUE) <= day)).toList();
        }

        public boolean advance(net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget budget) {
            while (index < recipients.size()) {
                if (!budget.trySpend()) return false;
                var recipient = recipients.get(index);
                payWithBonus(recipient.getKey(), day, recipient.getValue());
                index++;
            }
            return true;
        }
    }

    public int payForDay(UUID player, int day) { return payForDay(player, day, false); }

    public int payForDay(UUID player, int day, boolean roleBonus) {
        return payWithBonus(player, day, roleBonus || compensationDay.getOrDefault(player, Integer.MAX_VALUE) <= day);
    }

    private int payWithBonus(UUID player, int day, boolean compensation) {
        if (day < 1) throw new IllegalArgumentException("Day must be positive");
        Integer previous = lastPaidDay.get(player);
        if (previous != null) {
            if (previous == day) return 0;
            if (previous > day) throw new IllegalStateException("Income day moved backwards");
        }
        int payment = Math.addExact(policy.minimumDailyIncome(), selectSupplement(player, day, compensation));
        UUID recipient = java.util.Objects.requireNonNull(destination.apply(player, day));
        wallets.credit(recipient, payment);
        lastPaidDay.put(player, day);
        if (compensation) compensationDay.remove(player);
        if (!recipient.equals(player)) transfers.accept(new DailyIncomeTransferRecord(player, recipient, payment, day));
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
