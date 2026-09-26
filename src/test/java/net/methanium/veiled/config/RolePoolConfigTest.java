package net.methanium.veiled.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;

import org.junit.jupiter.api.Test;

class RolePoolConfigTest {
    @Test
    void disabledRoleIsNotEnabled() {
        RolePoolConfig pool = new RolePoolConfig(Set.of("monk"));

        assertFalse(pool.enabled("monk"));
        assertTrue(pool.enabled("chef"));
    }

    @Test
    void waitingConfigPreservesRolePool() {
        RolePoolConfig pool = new RolePoolConfig(Set.of("monk"));
        WaitingConfig waiting = new WaitingConfig(null, "base", GameConfigOverrides.none()).withRolePool(pool);

        assertEquals(pool, waiting.rolePool());
    }
}
