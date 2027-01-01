package net.methanium.veiled.infrastructure.navigation.storage;

import net.methanium.veiled.infrastructure.navigation.direction.DirectionFile;

public interface NavigationSourceLease extends AutoCloseable {
    NavigationMetadata metadata();
    NavigationValidationReceipt validationReceipt();
    DirectionFile directions();
    NavigationSourceLease retain();
    @Override void close();
}
