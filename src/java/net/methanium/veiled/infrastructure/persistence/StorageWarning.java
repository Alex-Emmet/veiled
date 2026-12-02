package net.methanium.veiled.infrastructure.persistence;

import java.io.IOException;
import java.util.Objects;

public record StorageWarning(String operation, IOException cause) {
    public StorageWarning {
        Objects.requireNonNull(operation);
        Objects.requireNonNull(cause);
    }
}
