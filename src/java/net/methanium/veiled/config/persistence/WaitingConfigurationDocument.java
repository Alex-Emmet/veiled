package net.methanium.veiled.config.persistence;

import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.config.model.WaitingConfig;
import net.methanium.veiled.config.validation.ConfigValidator;

public record WaitingConfigurationDocument(int schema, UUID commitId, long revision, WaitingConfig config,
        UUID operationId, String operationDigest) {
    public static final int CURRENT_SCHEMA = 1;

    public WaitingConfigurationDocument {
        Objects.requireNonNull(commitId);
        Objects.requireNonNull(config);
        if (schema != CURRENT_SCHEMA || revision < 0) throw new IllegalArgumentException("Unsupported waiting document");
        if ((operationId == null) != (operationDigest == null)) throw new IllegalArgumentException("Incomplete operation identity");
        if (operationDigest != null && !operationDigest.matches("[a-f0-9]{64}")) {
            throw new IllegalArgumentException("Invalid waiting operation digest");
        }
        ConfigValidator.validate(config);
    }
}
