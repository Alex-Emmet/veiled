package net.methanium.veiled.game.mechanics.action.effect.knowledge;

import net.methanium.veiled.game.knowledge.information.delivery.*;
import net.methanium.veiled.game.knowledge.information.domain.*;
import net.methanium.veiled.game.knowledge.information.value.*;

import java.util.UUID;
import net.methanium.veiled.game.knowledge.information.delivery.InformationValidity;

import java.util.Objects;
import net.methanium.veiled.game.knowledge.information.domain.InformationDomain;
import net.methanium.veiled.game.knowledge.information.value.InformationSubject;
import net.methanium.veiled.game.knowledge.information.delivery.InformationModificationPolicy;
import net.methanium.veiled.game.knowledge.information.delivery.InformationRecipientPolicy;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.knowledge.information.delivery.ObservationType;

public record ObservationRequest(
    UUID observer,
    InformationSubject subject,
    ObservationType type,
    InformationValue mechanicalValue,
    InformationRecipientPolicy recipientPolicy,
    InformationModificationPolicy modificationPolicy,
    InformationDomain domain,
    boolean forceUnreliable,
    InformationValidity validity,
    PreparedInformationDomain preparedDomain
) {
    public ObservationRequest {
        Objects.requireNonNull(validity);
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

    public ObservationRequest(UUID observer, InformationSubject subject, ObservationType type,
            InformationValue mechanicalValue, InformationRecipientPolicy recipientPolicy,
            InformationModificationPolicy modificationPolicy, InformationDomain domain,
            boolean forceUnreliable, InformationValidity validity) {
        this(observer, subject, type, mechanicalValue, recipientPolicy, modificationPolicy,
            domain, forceUnreliable, validity, null);
    }

    public ObservationRequest withPreparedDomain(PreparedInformationDomain prepared) {
        if (modificationPolicy != InformationModificationPolicy.MODIFIABLE) {
            throw new IllegalStateException("FIXED observation does not need a prepared domain");
        }
        return new ObservationRequest(observer, subject, type, mechanicalValue, recipientPolicy,
            modificationPolicy, domain, forceUnreliable, validity, Objects.requireNonNull(prepared));
    }

    public static ObservationRequest modifiable(UUID observer, InformationSubject subject, ObservationType type,
            InformationValue truth, InformationRecipientPolicy recipient, InformationDomain domain) {
        return new ObservationRequest(observer, subject, type, truth, recipient,
            InformationModificationPolicy.MODIFIABLE, domain, false, new InformationValidity.Always());
    }

    public static ObservationRequest fixed(UUID observer, InformationSubject subject, ObservationType type,
            InformationValue truth, InformationRecipientPolicy recipient) {
        return new ObservationRequest(observer, subject, type, truth, recipient,
            InformationModificationPolicy.FIXED, null, false, new InformationValidity.Always());
    }

    public ObservationRequest withValidity(InformationValidity value) {
        return new ObservationRequest(observer, subject, type, mechanicalValue, recipientPolicy, modificationPolicy,
            domain, forceUnreliable, value, preparedDomain);
    }

    public ObservationRequest forcedUnreliable() {
        if (modificationPolicy == InformationModificationPolicy.FIXED) {
            throw new IllegalStateException("Cannot force a FIXED observation to unreliable");
        }
        return new ObservationRequest(observer, subject, type, mechanicalValue, recipientPolicy, modificationPolicy,
            domain, true, validity, preparedDomain);
    }
}
