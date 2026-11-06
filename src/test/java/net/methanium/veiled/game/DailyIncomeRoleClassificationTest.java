package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.economy.IncomeService;
import net.methanium.veiled.game.economy.WalletService;
import net.methanium.veiled.game.role.RoleRegistry;

class DailyIncomeRoleClassificationTest {
    @BeforeEach
    void initializeRoles() {
        net.methanium.veiled.game.ability.AbilityRegistry.initialize();
        RoleRegistry.initialize();
    }

    @Test
    void dailyBonusUsesStartingArchetypeAfterTransformation() {
        assertIncomeBonus("butler", "monk", true);
        assertIncomeBonus("imp", "monk", true);
        assertIncomeBonus("monk", "imp", false);
    }

    private static void assertIncomeBonus(String startingRole, String transformedRole, boolean expectedBonus) {
        var session = TestSessionFactory.createConfiguredRoles(81L, TestSessionFactory.fastConfig().build(),
            Set.of(), startingRole, "monk", "saint");
        var player = session.playersBySeat().getFirst();
        session.roles().transform(player.id(), session.content().role(transformedRole));
        int before = session.itemSystems().wallets().balance(player.id());

        WalletService expectedWallet = new WalletService();
        expectedWallet.initialize(player.id(), 0);
        var expectedIncome = new IncomeService(session.matchParameters().economy().income(), session.seed(), expectedWallet);
        int expectedPayment = expectedIncome.payForDay(player.id(), 1, expectedBonus);
        session.beginMorningItems(1);

        assertEquals(expectedPayment, session.itemSystems().wallets().balance(player.id()) - before,
            startingRole + " transformed into " + transformedRole);
    }
}
