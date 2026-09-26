package net.methanium.veiled.journal;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.history.MatchLedger;
import net.methanium.veiled.game.history.RecordedFact;
import net.methanium.veiled.game.information.Observation;

public final class NarrativeDossierBuilder {
    private final GameSession session;
    private final MatchLedger ledger;
    private final JournalFormatter format;

    public NarrativeDossierBuilder(GameSession session, MatchLedger ledger) {
        this.session = session;
        this.ledger = ledger;
        java.util.LinkedHashMap<java.util.UUID, String> names = new java.util.LinkedHashMap<>();
        session.playersBySeat().forEach(player -> names.put(player.id(), session.playerName(player.id())));
        this.format = new JournalFormatter(names);
    }

    public NarrativeDossier build() {
        KnowledgeBoundaryRenderer boundaries = new KnowledgeBoundaryRenderer();
        List<InformationExplanation> information = ledger.timeline().stream()
            .filter(fact -> fact.value() instanceof Observation)
            .map(fact -> explain(fact, (Observation) fact.value(), boundaries)).toList();
        Set<String> roles = new LinkedHashSet<>();
        ledger.initialPlayers().forEach(player -> {
            roles.add(player.actualRole().roleId()); roles.add(player.apparentRole().roleId());
        });
        information.forEach(value -> {
            var delivered = value.deliveredValue();
            switch (delivered.type()) {
                case ROLE -> roles.add(delivered.roleId());
                case ROLES -> roles.addAll(delivered.roleIds());
                case CANDIDATE_ROLE -> {
                    if (!delivered.candidateRole().noneInPlay()) roles.add(delivered.candidateRole().roleId());
                }
                case PLAYER_ROLE_PAIRS -> delivered.playerRoles().forEach(pair -> roles.add(pair.roleId()));
                case GRIMOIRE -> delivered.grimoire().forEach(entry -> roles.add(entry.roleId()));
                default -> { }
            }
            value.provenance().registrations().forEach(registration -> {
                roles.add(registration.actualIdentity().roleId()); roles.add(registration.registeredIdentity().roleId());
            });
        });
        ledger.roleChanges().forEach(change -> roles.add(change.newRole()));
        ledger.knowledgeGrants().forEach(grant -> {
            var value = grant.entry().value();
            if (value.roleId() != null && value.type() == net.methanium.veiled.game.information.InformationValueType.ROLE)
                roles.add(value.roleId());
            if (value.type() == net.methanium.veiled.game.information.InformationValueType.ROLES)
                roles.addAll(value.roleIds());
        });
        var counts = session.publicPreset().countsFor(session.players().size());
        String publicSetup = "Archetype preset: " + session.publicPreset().id() + ". Base roster: "
            + counts.villagers() + " Villager, " + counts.burdeners() + " Burdener, "
            + counts.accomplices() + " Accomplice, " + counts.instigators() + " Instigator slots. "
            + "Players knew roles in the possible-role pool could appear, but not the selected roles.";
        return new NarrativeDossier(ledger.initialPlayers(), information, ledger.timeline(),
            new PostGameNarrativeAnalyzer(format).analyze(ledger), ledger.outcome().orElse(null), roles, publicSetup);
    }

    private InformationExplanation explain(RecordedFact<?> fact, Observation observation,
            KnowledgeBoundaryRenderer boundaries) {
        return new InformationExplanation(fact.id(), observation.observer(), observation.sourceAbilityId(),
            observation.mechanicalValue(), observation.deliveredValue(), observation.unreliable(),
            observation.provenance(), boundaries.describe(observation.deliveredValue()));
    }
}
