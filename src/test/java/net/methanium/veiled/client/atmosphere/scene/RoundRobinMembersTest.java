package net.methanium.veiled.client.atmosphere.scene;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

final class RoundRobinMembersTest {
    @Test
    void advancesAcrossRepeatedBudgetExhaustion() {
        var members = new RoundRobinMembers<Integer>();
        for (int id = 0; id < 8; id++) members.add(id);

        var clock = new AtomicLong();
        int examined = 0;
        for (int frame = 0; frame < 4; frame++) {
            var budget = new SceneCaptureBudget(clock::get, 4, 1, 0);
            while (budget.hasActorDiscoveryTime()) {
                assertEquals(examined++, members.next());
                clock.incrementAndGet();
            }
            assertTrue(budget.tryStartActor());
            clock.incrementAndGet();
        }
        assertEquals(members.size(), examined);
        assertEquals(0, members.next());
    }

    @Test
    void tracksObjectIdentityAndRepairsCursorWhenMembershipChanges() {
        var members = new RoundRobinMembers<String>();
        var original = new String("reused id");
        var replacement = new String("reused id");
        members.add(original);
        members.add(original);
        members.add(replacement);
        assertEquals(2, members.size());

        members.remove(original);
        assertSame(replacement, members.next());
        members.add(original);
        assertSame(replacement, members.next());
        assertSame(original, members.next());

        members.clear();
        assertNull(members.next());
        members.add(original);
        assertSame(original, members.next());
    }
}
