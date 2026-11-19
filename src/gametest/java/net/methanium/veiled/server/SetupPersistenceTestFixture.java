package net.methanium.veiled.server;

import java.util.function.BooleanSupplier;

final class SetupPersistenceTestFixture {
    private SetupPersistenceTestFixture() {}

    static void await(GameManager manager, BooleanSupplier complete) {
        manager.server.managedBlock(() -> {
            manager.configuration.tickPersistence();
            if (manager.hostedMaps != null) manager.hostedMaps.tickPersistence();
            return complete.getAsBoolean();
        });
    }
}
