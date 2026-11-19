package net.methanium.veiled.game.knowledge.information.delivery;

import java.util.List;
import java.util.Set;

import net.methanium.veiled.game.knowledge.information.registration.RegistrationResolution;

public record InformationProvenance(List<RegistrationResolution> registrations,
        Set<InformationUnreliabilityCause> unreliabilityCauses) {
    public InformationProvenance {
        registrations = List.copyOf(registrations);
        unreliabilityCauses = Set.copyOf(unreliabilityCauses);
    }

    public static InformationProvenance empty() { return new InformationProvenance(List.of(), Set.of()); }
}
