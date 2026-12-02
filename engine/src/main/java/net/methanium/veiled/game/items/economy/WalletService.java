package net.methanium.veiled.game.items.economy;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public final class WalletService {
    private final Map<UUID, Integer> balances = new HashMap<>();

    public void initialize(UUID player, int amount) {
        if (amount < 0 || balances.putIfAbsent(player, amount) != null) {
            throw new IllegalStateException("Wallet already initialized or invalid amount");
        }
    }

    public int balance(UUID player) { return balances.getOrDefault(player, 0); }

    public boolean debit(UUID player, int amount) {
        if (amount < 0) throw new IllegalArgumentException("Negative debit");
        int balance = balance(player);
        if (balance < amount) return false;
        balances.put(player, balance - amount);
        return true;
    }

    public void credit(UUID player, int amount) {
        if (amount < 0) throw new IllegalArgumentException("Negative credit");
        balances.compute(player, (ignored, previous) -> Math.addExact(previous == null ? 0 : previous, amount));
    }
}
