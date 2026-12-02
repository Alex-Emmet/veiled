package net.methanium.veiled.game.item;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.UUID;
import net.methanium.veiled.game.items.economy.IncomePolicy;
import net.methanium.veiled.game.items.economy.IncomeService;
import net.methanium.veiled.game.items.economy.WalletService;
import org.junit.jupiter.api.Test;

class IncomeServiceRetryTest {
    @Test
    void failedSecondCreditLeavesFirstPaidAndSecondRetryable() {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        WalletService wallets = new WalletService();
        wallets.initialize(first, 0);
        wallets.initialize(second, Integer.MAX_VALUE);
        IncomeService income = new IncomeService(new IncomePolicy(1, java.util.List.of(0),
            java.util.List.of(1), java.util.List.of(1)), 1, wallets);

        assertEquals(1, income.payForDay(first, 1, false));
        assertThrows(ArithmeticException.class, () -> income.payForDay(second, 1, false));
        wallets.debit(second, 1);

        assertEquals(0, income.payForDay(first, 1, false));
        assertEquals(1, income.payForDay(second, 1, false));
        assertEquals(1, wallets.balance(first));
        assertEquals(Integer.MAX_VALUE, wallets.balance(second));
    }
}
