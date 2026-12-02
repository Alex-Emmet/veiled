package net.methanium.veiled.map.publication;

import net.methanium.veiled.map.persistence.MapRepository;

public record PublicationRecoveryEvidence(MapRepository.PersistedDefinition receipt,
        boolean verifiedNotCommitted, boolean finalized) {
    public static final PublicationRecoveryEvidence UNKNOWN = new PublicationRecoveryEvidence(null, false, false);

    public PublicationRecoveryEvidence {
        if (receipt != null && verifiedNotCommitted || finalized && receipt == null && !verifiedNotCommitted)
            throw new IllegalArgumentException("Inconsistent publication recovery evidence");
    }
}
