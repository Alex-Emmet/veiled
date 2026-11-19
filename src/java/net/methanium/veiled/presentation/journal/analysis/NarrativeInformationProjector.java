package net.methanium.veiled.presentation.journal.analysis;

import net.methanium.veiled.presentation.journal.model.*;
import net.methanium.veiled.presentation.journal.render.*;

import net.methanium.veiled.game.knowledge.information.value.*;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import net.methanium.veiled.game.history.information.KnowledgeGrantRecord;
import net.methanium.veiled.game.history.RecordedFact;
import net.methanium.veiled.game.knowledge.information.delivery.Observation;
import net.methanium.veiled.game.knowledge.information.registration.RegistrationIdentity;
import net.methanium.veiled.game.knowledge.information.registration.RegistrationResolution;
import net.methanium.veiled.presentation.text.GameTerm;

final class NarrativeInformationProjector {
    private final JournalFormatter format;
    private final NarrativeSourceLabeler sourceLabels;
    private final JournalInformationRenderer information;
    private final KnowledgeBoundaryRenderer boundaries = new KnowledgeBoundaryRenderer();
    private final NarrativeUnreliabilityRenderer unreliability = new NarrativeUnreliabilityRenderer();

    NarrativeInformationProjector(JournalFormatter format, NarrativeSourceLabeler sourceLabels) {
        this.format = format;
        this.sourceLabels = sourceLabels;
        information = new JournalInformationRenderer(format);
    }

    Optional<NarrativeInformation> project(RecordedFact<?> fact) {
        if (fact.value() instanceof Observation observation) return Optional.of(observation(fact, observation));
        if (fact.value() instanceof KnowledgeGrantRecord grant) return Optional.of(knowledgeGrant(fact, grant));
        return Optional.empty();
    }

    NarrativeInformation observation(RecordedFact<?> fact, Observation observation) {
        String delivered = information.render(observation, observation.deliveredValue());
        String mechanical = observation.mechanicalValue().equals(observation.deliveredValue()) ? null
            : information.render(observation, observation.mechanicalValue());
        var registrations = observation.provenance().registrations().stream().filter(RegistrationResolution::changed)
            .map(value -> new NarrativeRegistration(value.subject(), registrationIdentity(value.actualIdentity()),
                registrationIdentity(value.registeredIdentity()))).toList();
        Set<GameTerm> terms = new LinkedHashSet<>(unreliability.terminology(observation.provenance().unreliabilityCauses()));
        terms.addAll(valueTerminology(observation.deliveredValue()));
        if (observation.unreliable()) terms.add(GameTerm.UNRELIABLE_INFORMATION);
        if (!registrations.isEmpty()) {
            terms.add(GameTerm.REGISTRATION);
            terms.add(GameTerm.TRUE_IDENTITY);
        }
        String reliability = unreliability.describe(observation);
        if (observation.unreliable() && reliability == null)
            reliability = "the recorded information was unreliable; no cause was recorded";
        return new NarrativeInformation(fact.id(), observation.observer(), NarrativeVocabulary.phase(fact.context().phase()),
            sourceLabels.information(observation.observer(), observation.sourceAbilityId()), delivered, mechanical,
            reliability,
            boundaries.describe(observation.deliveredValue()), registrations, terms);
    }

    NarrativeInformation knowledgeGrant(RecordedFact<?> fact, KnowledgeGrantRecord grant) {
        return new NarrativeInformation(fact.id(), grant.recipient(), NarrativeVocabulary.phase(fact.context().phase()),
            sourceLabels.information(grant.recipient(), grant.sourceAbilityId()),
            information.render(grant.sourceAbilityId(), grant.entry().value()), null, null,
            boundaries.describe(grant.entry().value()), List.of(), valueTerminology(grant.entry().value()));
    }

    private Set<GameTerm> valueTerminology(net.methanium.veiled.game.knowledge.information.value.InformationValue value) {
        return switch (value.type()) {
            case CANDIDATE_ROLE, PLAYER_ROLE_PAIRS -> Set.of(GameTerm.REGISTRATION);
            case GRIMOIRE -> Set.of(GameTerm.GRIMOIRE);
            default -> Set.of();
        };
    }

    private String registrationIdentity(RegistrationIdentity identity) {
        return format.role(identity.roleId()) + " [" + (identity.team() == net.methanium.veiled.game.content.role.definition.Team.BAD
            ? "Evil" : format.team(identity.team())) + ", " + format.archetype(identity.archetype()) + "]";
    }
}
