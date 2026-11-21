package net.methanium.veiled.infrastructure.navigation.storage;

import java.io.IOException;

public final class NavigationCapacityException extends IOException {
    NavigationCapacityException(String message) {
        super(message);
    }
}
