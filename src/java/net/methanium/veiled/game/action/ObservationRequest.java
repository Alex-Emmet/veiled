package net.methanium.veiled.game.action;

import java.util.UUID;

import java.util.Objects;
import net.methanium.veiled.game.information.InformationDomain;
import net.methanium.veiled.game.information.InformationSubject;
import net.methanium.veiled.game.information.InformationModificationPolicy;
import net.methanium.veiled.game.information.InformationRecipientPolicy;
import net.methanium.veiled.game.information.InformationValue;
import net.methanium.veiled.game.information.ObservationType;

public record ObservationRequest(
    UUID observer,
    InformationSubject subject,
    ObservationType type,
    InformationValue mechanicalValue,
    InformationRecipientPolicy recipientPolicy,
    InformationModificationPolicy modificationPolicy,
    InformationDomain domain,
    boolean forceUnreliable
) {
    public ObservationRequest {
        Objects.requireNonNull(observer);
        Objects.requireNonNull(subject);
        Objects.requireNonNull(type);
        Objects.requireNonNull(mechanicalValue);
        Objects.requireNonNull(recipientPolicy);
        Objects.requireNonNull(modificationPolicy);
        if (modificationPolicy == InformationModificationPolicy.MODIFIABLE && domain == null) {
            throw new IllegalArgumentException("Modifiable observation requires an information domain");
        }
    }

    public static ObservationRequest modifiable(UUID observer, InformationSubject subject, ObservationType type,
            InformationValue truth, InformationRecipientPolicy recipient, InformationDomain domain) {
        return new ObservationRequest(observer, subject, type, truth, recipient,
            InformationModificationPolicy.MODIFIABLE, domain, false);
    }

    public static ObservationRequest fixed(UUID observer, InformationSubject subject, ObservationType type,
            InformationValue truth, InformationRecipientPolicy recipient) {
        return new ObservationRequest(observer, subject, type, truth, recipient,
            InformationModificationPolicy.FIXED, null, false);
    }

    public ObservationRequest forcedUnreliable() {
        if (modificationPolicy == InformationModificationPolicy.FIXED) {
            throw new IllegalStateException("Cannot force a FIXED observation to unreliable");
        }
        return new ObservationRequest(observer, subject, type, mechanicalValue, recipientPolicy, modificationPolicy,
            domain, true);
    }
}
